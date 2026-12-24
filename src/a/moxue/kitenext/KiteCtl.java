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
import java.util.List;
import java.util.Set;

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
                + "cp " + new File(c, "kite-next").getAbsolutePath() + " " + BIN_PATH + " && "
                + "cp " + new File(c, "kite-ebpf").getAbsolutePath() + " " + BPF_PATH + " && "
                + "if [ ! -f " + RULES_DIR + "/cn_direct.txt ]; then cp " + new File(c, "cn_direct.txt").getAbsolutePath() + " " + RULES_DIR + "/cn_direct.txt; fi && "
                + "if [ ! -f " + RULES_DIR + "/proxy_domains.txt ]; then cp " + new File(c, "proxy_domains.txt").getAbsolutePath() + " " + RULES_DIR + "/proxy_domains.txt; fi && "
                + "if [ ! -f " + RULES_DIR + "/cn_cidrs.txt ]; then cp " + new File(c, "cn_cidrs.txt").getAbsolutePath() + " " + RULES_DIR + "/cn_cidrs.txt; fi && "
                + "chmod 755 " + BIN_PATH + " && chmod 644 " + BPF_PATH + " " + RULES_DIR + "/*.txt && "
                + "if [ ! -f " + CFG_PATH + " ]; then "
                + "printf '[listen]\\ntcp_port = 12346\\n[policy]\\ndirect_cn_defaults = true\\n"
                + "direct_domains_file = \"" + RULES_DIR + "/cn_direct.txt\"\\n"
                + "proxy_domains_file = \"" + RULES_DIR + "/proxy_domains.txt\"\\n"
                + "direct_cidrs_file = \"" + RULES_DIR + "/cn_cidrs.txt\"\\n"
                + "[control]\\nuds_path = \"" + SOCK_PATH + "\"\\nallowed_uids = [0, 2000, " + uid + "]\\n' > "
                + CFG_PATH + " && chmod 600 " + CFG_PATH + "; "
                + "fi";
        execSu(cmd);
    }

    public static void startDaemon(Context ctx, Set<String> skipUids, String mode) throws Exception {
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
        String cmd = "if [ -f " + PID_PATH + " ]; then kill -TERM $(cat " + PID_PATH
                + ") 2>/dev/null || true; sleep 0.2; fi; "
                + "rm -f " + LOG_PATH + "; "
                + "nohup " + BIN_PATH + " m1-test --bpf " + BPF_PATH
                + " --config " + CFG_PATH + skipArgs
                + " >" + LOG_PATH + " 2>&1 </dev/null & echo $! > " + PID_PATH + "; sleep 0.9";
        execSu(cmd);
        if (mode != null && !"rule".equals(mode)) {
            sendCommand("{\"cmd\":\"set_mode\",\"mode\":\"" + mode + "\"}");
        }
    }

    public static void stopDaemon() throws Exception {
        execSu("if [ -f " + PID_PATH + " ]; then kill -TERM $(cat " + PID_PATH
                + ") 2>/dev/null || true; rm -f " + PID_PATH + "; fi; sleep 0.4");
    }

    /** Trigger a live zero-downtime hot reload of PolicySnapshot + DomainRules from kite.toml. */
    public static boolean hotReloadFromDisk() {
        try {
            String toml = execSu("cat " + CFG_PATH + " 2>/dev/null");
            if (toml.isEmpty()) return false;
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
        p.waitFor();
        return sb.toString().trim();
    }
}
