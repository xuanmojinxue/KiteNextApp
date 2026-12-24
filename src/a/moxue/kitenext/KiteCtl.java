package a.moxue.kitenext;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Shared control-plane & daemon lifecycle helper.
 *
 * Connects directly to Linux abstract namespace socket {@code @kitenext_ctl}
 * (kernel {@code SO_PEERCRED} UID auth, <0.5ms, zero {@code su} spawning per
 * poll) and only falls back to {@code su -c kite-next ctl} when needed.
 */
public final class KiteCtl {
    public static final String BASE_DIR = "/data/adb/kite-next";
    public static final String BIN_PATH = BASE_DIR + "/bin/kite-next";
    public static final String BPF_PATH = BASE_DIR + "/bin/kite-ebpf";
    public static final String CFG_PATH = BASE_DIR + "/kite.toml";
    public static final String LOG_PATH = BASE_DIR + "/kite-next.log";
    public static final String PID_PATH = BASE_DIR + "/kite-next.pid";
    public static final String SOCK_PATH = BASE_DIR + "/run/ctl.sock";
    public static final String ABSTRACT_SOCK = "kitenext_ctl";
    public static final String RULES_DIR = BASE_DIR + "/rules";
    public static final String BOOT_SCRIPT = "/data/adb/service.d/99-kitenext.sh";

    private KiteCtl() {}

    public static JSONObject sendCommand(String jsonLine) {
        // 1. Fast path: Linux abstract namespace UDS (bypasses /data/adb SELinux traversal).
        JSONObject resp = tryLocalSocket(
                new LocalSocketAddress(ABSTRACT_SOCK, LocalSocketAddress.Namespace.ABSTRACT), jsonLine);
        if (resp != null) return resp;

        // 2. Filesystem UDS path (if SELinux allows).
        resp = tryLocalSocket(
                new LocalSocketAddress(SOCK_PATH, LocalSocketAddress.Namespace.FILESYSTEM), jsonLine);
        if (resp != null) return resp;

        // 3. Fallback via su (for older daemons without abstract UDS).
        try {
            String safe = jsonLine.replace("'", "'\\''");
            String out = execSu(BIN_PATH + " ctl --sock " + SOCK_PATH + " '" + safe + "' 2>/dev/null");
            int start = out.indexOf('{');
            return start >= 0 ? new JSONObject(out.substring(start)) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONObject tryLocalSocket(LocalSocketAddress addr, String jsonLine) {
        LocalSocket sock = new LocalSocket();
        try {
            sock.setSoTimeout(900);
            sock.connect(addr);
            OutputStream out = sock.getOutputStream();
            out.write((jsonLine + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = br.readLine();
            return line == null ? null : new JSONObject(line);
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
        }
    }

    public static void installAssets(Context ctx) throws IOException, InterruptedException {
        File c = ctx.getCacheDir();
        copyAsset(ctx, "kite-next", new File(c, "kite-next"));
        copyAsset(ctx, "kite-ebpf", new File(c, "kite-ebpf"));
        copyAsset(ctx, "cn_direct.txt", new File(c, "cn_direct.txt"));
        copyAsset(ctx, "proxy_domains.txt", new File(c, "proxy_domains.txt"));
        copyAsset(ctx, "cn_cidrs.txt", new File(c, "cn_cidrs.txt"));

        int uid = ctx.getApplicationInfo().uid;
        String cmd = "mkdir -p " + BASE_DIR + "/bin " + BASE_DIR + "/run " + RULES_DIR + " && "
                + "cp " + new File(c, "kite-next").getAbsolutePath() + " " + BIN_PATH + ".tmp && "
                + "chmod 755 " + BIN_PATH + ".tmp && mv -f " + BIN_PATH + ".tmp " + BIN_PATH + " && "
                + "cp " + new File(c, "kite-ebpf").getAbsolutePath() + " " + BPF_PATH + ".tmp && "
                + "chmod 644 " + BPF_PATH + ".tmp && mv -f " + BPF_PATH + ".tmp " + BPF_PATH + " && "
                + "if [ ! -f " + RULES_DIR + "/cn_direct.txt ]; then cp " + new File(c, "cn_direct.txt").getAbsolutePath() + " " + RULES_DIR + "/cn_direct.txt; fi && "
                + "if [ ! -f " + RULES_DIR + "/proxy_domains.txt ]; then cp " + new File(c, "proxy_domains.txt").getAbsolutePath() + " " + RULES_DIR + "/proxy_domains.txt; fi && "
                + "if [ ! -f " + RULES_DIR + "/cn_cidrs.txt ]; then cp " + new File(c, "cn_cidrs.txt").getAbsolutePath() + " " + RULES_DIR + "/cn_cidrs.txt; fi && "
                + "chmod 644 " + RULES_DIR + "/*.txt && "
                + "if [ ! -f " + CFG_PATH + " ]; then "
                + "printf '[listen]\\ntcp_port = 12346\\n[policy]\\ndirect_cn_defaults = true\\n"
                + "direct_domains_file = \"" + RULES_DIR + "/cn_direct.txt\"\\n"
                + "proxy_domains_file = \"" + RULES_DIR + "/proxy_domains.txt\"\\n"
                + "direct_cidrs_file = \"" + RULES_DIR + "/cn_cidrs.txt\"\\n"
                + "[control]\\nuds_path = \"" + SOCK_PATH + "\"\\nallowed_uids = [0, 2000, " + uid + "]\\n' > "
                + CFG_PATH + " && chmod 600 " + CFG_PATH + "; "
                + "fi";
        execSuChecked(cmd);
    }

    public static void startDaemon(Context ctx, Set<String> skipUids, String mode,
                                   boolean lanProxy, boolean hotspot, Map<String, String> appPins) throws Exception {
        installAssets(ctx);
        int selfUid = ctx.getApplicationInfo().uid;
        StringBuilder skipArgs = new StringBuilder();
        skipArgs.append(" --skip-uid ").append(selfUid);
        if (skipUids != null) {
            for (String u : skipUids) {
                if (u.matches("\\d+") && !u.equals(String.valueOf(selfUid))) {
                    skipArgs.append(" --skip-uid ").append(u);
                }
            }
        }
        stopDaemon();
        String cmd = "rm -f " + LOG_PATH + "; "
                + "nohup " + BIN_PATH + " m1-test --bpf " + BPF_PATH
                + " --config " + CFG_PATH + skipArgs
                + " >" + LOG_PATH + " 2>&1 </dev/null & echo $! > " + PID_PATH;
        execSuChecked(cmd);
        boolean ready = false;
        for (int i = 0; i < 25; i++) {
            Thread.sleep(150);
            JSONObject st = sendCommand("{\"cmd\":\"status\"}");
            if (st != null && st.optBoolean("ok", false)) {
                ready = true;
                break;
            }
        }
        if (!ready) {
            throw new IOException("守护进程启动超时，请检查日志");
        }
        if (mode != null && !"rule".equals(mode)) {
            JSONObject p = new JSONObject();
            p.put("cmd", "set_mode");
            p.put("mode", mode);
            sendCommand(p.toString());
        }
        if (lanProxy) {
            sendCommand("{\"cmd\":\"set_lan_proxy\",\"enabled\":true}");
        }
        if (hotspot) {
            setHotspotSharing(true);
        }
        if (appPins != null) {
            for (Map.Entry<String, String> e : appPins.entrySet()) {
                setAppPin(e.getKey(), e.getValue());
            }
        }
    }

    public static void startDaemon(Context ctx, Set<String> skipUids, String mode) throws Exception {
        startDaemon(ctx, skipUids, mode, false, false, null);
    }

    public static void stopDaemon() throws Exception {
        try {
            applyHotspotIptables(false);
        } catch (Exception ignored) {
        }
        execSu("if [ -f " + PID_PATH + " ]; then "
                + "PID=$(cat " + PID_PATH + " 2>/dev/null); "
                + "if [ -n \"$PID\" ]; then "
                + "kill -TERM $PID 2>/dev/null || true; "
                + "for i in 1 2 3 4 5 6 7 8 9 10; do "
                + "kill -0 $PID 2>/dev/null || break; sleep 0.15; done; "
                + "fi; rm -f " + PID_PATH + "; fi");
    }

    public static boolean setAppPin(String pkg, String nodeName) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("cmd", "set_app_pin");
            payload.put("pkg", pkg);
            payload.put("node", (nodeName == null || nodeName.isEmpty()) ? JSONObject.NULL : nodeName);
            JSONObject resp = sendCommand(payload.toString());
            return resp != null && resp.optBoolean("ok", false);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean setLanProxySharing(boolean enabled) {
        JSONObject resp = sendCommand("{\"cmd\":\"set_lan_proxy\",\"enabled\":" + enabled + "}");
        return resp != null && resp.optBoolean("ok", false);
    }

    public static boolean setHotspotSharing(boolean enabled) {
        try {
            applyHotspotIptables(enabled);
        } catch (Exception ignored) {
            if (enabled) return false;
        }
        JSONObject resp = sendCommand("{\"cmd\":\"set_hotspot\",\"enabled\":" + enabled + "}");
        return resp != null && resp.optBoolean("ok", false);
    }

    /** Cleanly install or remove targeted hotspot TCP REDIRECT iptables chain. */
    public static void applyHotspotIptables(boolean enable) throws Exception {
        String cleanup =
                "for iface in ap0 wlan1 swlan0 softap0 wlan2; do "
                + "iptables -t nat -D PREROUTING -i $iface -p tcp -j KITENEXT_AP 2>/dev/null || true; "
                + "done; "
                + "iptables -t nat -F KITENEXT_AP 2>/dev/null || true; "
                + "iptables -t nat -X KITENEXT_AP 2>/dev/null || true";
        if (!enable) {
            execSu(cleanup);
            return;
        }
        String setup = cleanup + "; "
                + "iptables -t nat -N KITENEXT_AP 2>/dev/null || true; "
                + "for net in 127.0.0.0/8 10.0.0.0/8 100.64.0.0/10 169.254.0.0/16 172.16.0.0/12 192.168.0.0/16 224.0.0.0/4; do "
                + "iptables -t nat -A KITENEXT_AP -d $net -j RETURN; "
                + "done; "
                + "iptables -t nat -A KITENEXT_AP -p tcp -j REDIRECT --to-ports 12348; "
                + "for iface in ap0 wlan1 swlan0 softap0 wlan2; do "
                + "if ip link show $iface >/dev/null 2>&1; then "
                + "iptables -t nat -I PREROUTING 1 -i $iface -p tcp -j KITENEXT_AP; "
                + "fi; "
                + "done";
        execSu(setup);
    }

    public static String getWifiIp() {
        try {
            String out = execSu("ip -4 addr show wlan0 2>/dev/null | sed -n 's/.*inet \\([0-9.]*\\)\\/.*/\\1/p' | head -n 1");
            return out.trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    public static void setBootAutoStart(Context ctx, boolean enable, Set<String> skipUids) throws Exception {
        if (!enable) {
            execSu("rm -f " + BOOT_SCRIPT);
            return;
        }
        installAssets(ctx);
        int selfUid = ctx.getApplicationInfo().uid;
        StringBuilder skipArgs = new StringBuilder();
        skipArgs.append(" --skip-uid ").append(selfUid);
        if (skipUids != null) {
            for (String u : skipUids) {
                if (u.matches("\\d+") && !u.equals(String.valueOf(selfUid))) {
                    skipArgs.append(" --skip-uid ").append(u);
                }
            }
        }
        String script = "#!/system/bin/sh\n"
                + "until [ \"$(getprop sys.boot_completed)\" = \"1\" ]; do sleep 2; done\n"
                + "sleep 3\n"
                + "[ -x " + BIN_PATH + " ] || exit 0\n"
                + "[ -f " + CFG_PATH + " ] || exit 0\n"
                + "nohup " + BIN_PATH + " m1-test --bpf " + BPF_PATH
                + " --config " + CFG_PATH + skipArgs
                + " >" + LOG_PATH + " 2>&1 </dev/null & echo $! > " + PID_PATH + "\n";
        String safe = script.replace("'", "'\\''");
        execSu("mkdir -p /data/adb/service.d && printf '%s' '" + safe + "' > " + BOOT_SCRIPT
                + " && chmod 755 " + BOOT_SCRIPT);
    }

    public static boolean isBootAutoStartEnabled() {
        try {
            return "1".equals(execSu("[ -x " + BOOT_SCRIPT + " ] && echo 1 || echo 0").trim());
        } catch (Exception ignored) {
            return false;
        }
    }

    public static Map<String, String> decodePinsJson(String raw) {
        Map<String, String> map = new java.util.HashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = obj.optString(k, "");
                if (!v.isEmpty()) map.put(k, v);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    public static String encodePinsJson(Map<String, String> map) {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, String> e : map.entrySet()) {
            try {
                obj.put(e.getKey(), e.getValue());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    /** Trigger a live zero-downtime hot reload of PolicySnapshot + DomainRules from kite.toml. */
    public static boolean hotReloadFromDisk() {
        return hotReloadWithRulesDir(null);
    }

    /** Hot reload using a specific immutable versioned rules directory when supplied. */
    public static boolean hotReloadWithRulesDir(String rulesDirOverride) {
        try {
            String toml = execSu("cat " + CFG_PATH + " 2>/dev/null");
            if (toml.isEmpty()) return false;
            if (rulesDirOverride != null && !rulesDirOverride.isEmpty()) {
                toml = toml.replaceAll(
                        "(?m)^direct_domains_file\\s*=\\s*\"[^\"]*\"",
                        "direct_domains_file = \"" + rulesDirOverride + "/cn_direct.txt\"");
                toml = toml.replaceAll(
                        "(?m)^proxy_domains_file\\s*=\\s*\"[^\"]*\"",
                        "proxy_domains_file = \"" + rulesDirOverride + "/proxy_domains.txt\"");
            }
            JSONObject payload = new JSONObject();
            payload.put("cmd", "reload");
            payload.put("toml", toml);
            JSONObject resp = sendCommand(payload.toString());
            return resp != null && resp.optBoolean("ok", false);
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Parse configured node names directly from kite.toml (without exposing secrets). */
    public static List<String> readNodeNamesFromConfig() {
        List<String> names = new ArrayList<>();
        try {
            String out = execSu("grep -E '^name = ' " + CFG_PATH + " 2>/dev/null");
            for (String line : out.split("\n")) {
                String t = line.trim();
                int q1 = t.indexOf('"');
                int q2 = t.lastIndexOf('"');
                if (q1 >= 0 && q2 > q1) {
                    names.add(t.substring(q1 + 1, q2));
                }
            }
        } catch (Exception ignored) {
        }
        return names;
    }

    private static void copyAsset(Context ctx, String name, File dest) throws IOException {
        try (InputStream in = ctx.getAssets().open(name);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    public static String execSuChecked(String command) throws IOException, InterruptedException {
        Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        boolean done = p.waitFor(30, TimeUnit.SECONDS);
        if (!done) {
            p.destroyForcibly();
            throw new IOException("su 命令执行超时");
        }
        String out = sb.toString().trim();
        int code = p.exitValue();
        if (code != 0) {
            throw new IOException("su 命令失败 (exit=" + code + ")" + (out.isEmpty() ? "" : ": " + out));
        }
        return out;
    }

    public static String execSu(String command) throws IOException, InterruptedException {
        Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        boolean done = p.waitFor(30, TimeUnit.SECONDS);
        if (!done) {
            p.destroyForcibly();
            throw new IOException("su 命令执行超时");
        }
        return sb.toString().trim();
    }
}
