package a.moxue.kitenext;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Fetches subscription URLs via Android's native {@link HttpURLConnection}
 * (using system {@code netd} DNS — immune to static {@code musl} resolv.conf
 * failures on Android) or accepts raw {@code vless://} / {@code hysteria2://}
 * share links directly, then hands the payload file to {@code kite-next sync-sub --from-file}.
 */
public final class SubFetcher {
    private SubFetcher() {}

    public static String syncFromInput(Context ctx, String input) throws Exception {
        String trimmed = input.trim();
        String body;
        if (trimmed.startsWith("https://")) {
            body = downloadHttps(trimmed);
        } else if (trimmed.startsWith("vless://")
                || trimmed.startsWith("hysteria2://")
                || trimmed.startsWith("hy2://")) {
            body = trimmed + "\n";
        } else {
            throw new IllegalArgumentException("请输入 https:// 订阅地址或 vless:// / hysteria2:// 节点链接");
        }

        KiteCtl.installAssets(ctx);
        File tmp = new File(ctx.getCacheDir(), "sub_body.tmp");
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
            }
            return KiteCtl.execSu(
                    KiteCtl.BIN_PATH + " sync-sub --from-file " + tmp.getAbsolutePath()
                            + " --out " + KiteCtl.CFG_PATH + " 2>&1");
        } finally {
            // Always shred temporary subscription payload from app cache.
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static String downloadHttps(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "KiteNext/0.8");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IllegalStateException("订阅 HTTP " + code);
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }
}
