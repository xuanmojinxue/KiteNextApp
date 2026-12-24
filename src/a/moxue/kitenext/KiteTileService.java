package a.moxue.kitenext;

import android.content.Context;
import android.content.SharedPreferences;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class KiteTileService extends TileService {
    private static final String PREFS = "kitenext_prefs";
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    @Override
    public void onStartListening() {
        super.onStartListening();
        bg.execute(() -> updateTile(isRunning()));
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
            try {
                if (isRunning()) {
                    KiteCtl.stopDaemon();
                    KiteKeepAliveService.stop(this);
                } else {
                    SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                    Set<String> skips = prefs.getStringSet("skip_uids", new HashSet<>());
                    String mode = prefs.getString("routing_mode", "rule");
                    boolean lan = prefs.getBoolean("lan_proxy_enabled", false);
                    boolean hotspot = prefs.getBoolean("hotspot_enabled", false);
                    java.util.Map<String, String> pins = KiteCtl.decodePinsJson(prefs.getString("app_pins_json", ""));
                    KiteCtl.startDaemon(this, skips, mode, lan, hotspot, pins);
                    if (prefs.getBoolean("keep_alive_enabled", false)) {
                        KiteKeepAliveService.start(this, "eBPF 透明代理守护中");
                    }
                }
            } catch (Exception ignored) {
            }
            updateTile(isRunning());
        });
    }

    @Override
    public void onDestroy() {
        bg.shutdownNow();
        super.onDestroy();
    }

    private boolean isRunning() {
        JSONObject st = KiteCtl.sendCommand("{\"cmd\":\"status\"}");
        return st != null && st.optBoolean("ok", false);
    }

    private void updateTile(boolean active) {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("KiteNext");
        t.setSubtitle(active ? "已连接" : "未连接");
        t.updateTile();
    }
}
