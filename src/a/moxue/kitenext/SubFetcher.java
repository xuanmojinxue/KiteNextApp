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
    private static final int MAX_SUB_BYTES = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;

    private SubFetcher() {}

    public static String syncFromInput(Context ctx, String input) throws Exception {
        String trimmed = input.trim();
        String body;
        if (trimmed.startsWith("https://")) {
            body = downloadHttps(trimmed);
        } else if (trimmed.startsWith("vless://")
                || trimmed.startsWith("hysteria2://")
                || trimmed.startsWith("hy2://")) {
            if (trimmed.length() > MAX_SUB_BYTES) {
                throw new IllegalArgumentException("节点链接超过大小上限");
            }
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
            return KiteCtl.execSuChecked(
                    KiteCtl.BIN_PATH + " sync-sub --from-file " + tmp.getAbsolutePath()
                            + " --out " + KiteCtl.CFG_PATH + " 2>&1");
        } finally {
            // Always shred temporary subscription payload from app cache.
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static String downloadHttps(String initialUrl) throws Exception {
        String current = initialUrl;
        for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
            if (!current.startsWith("https://")) {
                throw new IllegalStateException("拒绝非 HTTPS 重定向");
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "KiteNext/0.9");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) {
                        throw new IllegalStateException("订阅重定向缺少 Location");
                    }
                    URL resolved = new URL(new URL(current), loc);
                    current = resolved.toString();
                    continue;
                }
                if (code != 200) {
                    throw new IllegalStateException("订阅 HTTP " + code);
                }
                long cl = conn.getContentLengthLong();
                if (cl > MAX_SUB_BYTES) {
                    throw new IllegalStateException("订阅体积超过 2 MiB 上限");
                }
                try (InputStream in = conn.getInputStream();
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_SUB_BYTES) {
                            throw new IllegalStateException("订阅体积超过 2 MiB 上限");
                        }
                        bos.write(buf, 0, n);
                    }
                    return new String(bos.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IllegalStateException("订阅重定向次数过多");
    }
}
