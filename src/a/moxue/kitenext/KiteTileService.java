package a.moxue.kitenext;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class KiteTileService extends TileService {
    private static final String BASE_DIR = "/data/adb/kite-next";
    private static final String BIN_PATH = BASE_DIR + "/bin/kite-next";
    private static final String BPF_PATH = BASE_DIR + "/bin/kite-ebpf";
    private static final String CFG_PATH = BASE_DIR + "/kite.toml";
    private static final String LOG_PATH = BASE_DIR + "/kite-next.log";
    private static final String PID_PATH = BASE_DIR + "/kite-next.pid";
    private static final String SOCK_PATH = BASE_DIR + "/run/ctl.sock";
    private static final String PREFS = "kitenext_prefs";
    private static final String KEY_SKIP_UIDS = "skip_uids";

    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    @Override
    public void onStartListening() {
        super.onStartListening();
        bg.execute(() -> updateTile(isDaemonRunning()));
    }

    @Override
    public void onClick() {
        super.onClick();
        Tile t = getQsTile();
        if (t != null) {
            t.setState(Tile.STATE_UNAVAILABLE);
            t.updateTile();
        }
        bg.execute(() -> {
            boolean running = isDaemonRunning();
            try {
                if (running) {
                    execSu("if [ -f " + PID_PATH + " ]; then kill -TERM $(cat " + PID_PATH
                            + ") 2>/dev/null || true; rm -f " + PID_PATH + "; fi; sleep 0.4");
                } else {
                    StringBuilder skipArgs = new StringBuilder();
                    int selfUid = getApplicationInfo().uid;
                    skipArgs.append(" --skip-uid ").append(selfUid);
                    SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                    Set<String> extra = prefs.getStringSet(KEY_SKIP_UIDS, new HashSet<>());
                    if (extra != null) {
                        for (String u : extra) {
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
                            + " >" + LOG_PATH + " 2>&1 </dev/null & echo $! > " + PID_PATH + "; sleep 0.8";
                    execSu(cmd);
                }
            } catch (Exception ignored) {
            }
            updateTile(isDaemonRunning());
        });
    }

    @Override
    public void onDestroy() {
        bg.shutdownNow();
        super.onDestroy();
    }

    private void updateTile(boolean active) {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("KiteNext");
        t.setSubtitle(active ? "已连接" : "未连接");
        t.updateTile();
    }

    private boolean isDaemonRunning() {
        LocalSocket sock = new LocalSocket();
        try {
            sock.setSoTimeout(1000);
            sock.connect(new LocalSocketAddress(SOCK_PATH, LocalSocketAddress.Namespace.FILESYSTEM));
            OutputStream out = sock.getOutputStream();
            out.write("{\"cmd\":\"status\"}\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = br.readLine();
            if (line != null) {
                return new JSONObject(line).optBoolean("ok", false);
            }
        } catch (Exception ignored) {
            // SELinux fallback via su ctl
        } finally {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
        try {
            Process p = new ProcessBuilder("su", "-c",
                    BIN_PATH + " ctl --sock " + SOCK_PATH + " '{\"cmd\":\"status\"}' 2>/dev/null")
                    .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = br.readLine()) != null) sb.append(l);
            }
            p.waitFor();
            int start = sb.indexOf("{");
            return start >= 0 && new JSONObject(sb.substring(start)).optBoolean("ok", false);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void execSu(String command) throws Exception {
        Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            while (br.readLine() != null) {
                // drain output
            }
        }
        p.waitFor();
    }
}
