package a.moxue.kitenext;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Downloads {@code geosite.dat} from the user's {@code xuanmojinxue/kite-rules-dat}
 * release branch using Android's native {@link HttpURLConnection} (so it uses
 * system netd DNS), parses the V2Ray protobuf wire format in pure Java, and
 * emits {@code cn_direct.txt} + {@code proxy_domains.txt}.
 */
public final class RuleUpdater {
    public static final String GEOSITE_SHA_URL =
            "https://raw.githubusercontent.com/xuanmojinxue/kite-rules-dat/release/geosite.dat.sha256sum";
    public static final String GEOSITE_URL =
            "https://raw.githubusercontent.com/xuanmojinxue/kite-rules-dat/release/geosite.dat";

    public static final String KEY_RULE_SHA = "rule_geosite_sha";
    public static final String KEY_RULE_UPDATED = "rule_last_updated_ms";
    public static final String KEY_AUTO_RULES = "auto_update_rules";
    private static final int MAX_SHA_BYTES = 4 * 1024;
    private static final int MAX_GEOSITE_BYTES = 32 * 1024 * 1024;

    private static final Set<String> DIRECT_CATS = new HashSet<>(Arrays.asList(
            "CN",
            "MERGED-CN",
            "MERGED-CN-MIRROR",
            "MERGED-CHINAMEDIA",
            "MERGED-DOUYIN",
            "MERGED-XIAOHONGSHU",
            "MERGED-BILIBILI",
            "SURFING-DIRECT",
            "MERGED-LAN"
    ));

    private static final Set<String> PROXY_CATS = new HashSet<>(Arrays.asList(
            "GEOLOCATION-!CN",
            "OPENAI",
            "GOOGLE",
            "TELEGRAM",
            "GITHUB"
    ));

    public static final class UpdateResult {
        public final boolean updated;
        public final int directCount;
        public final int proxyCount;
        public final String message;

        UpdateResult(boolean updated, int directCount, int proxyCount, String message) {
            this.updated = updated;
            this.directCount = directCount;
            this.proxyCount = proxyCount;
            this.message = message;
        }
    }

    private RuleUpdater() {}

    public static UpdateResult checkAndUpdate(Context ctx, SharedPreferences prefs, boolean force) throws Exception {
        String remoteSha = fetchText(GEOSITE_SHA_URL, MAX_SHA_BYTES).trim().split("\\s+")[0].toLowerCase();
        if (!remoteSha.matches("[0-9a-f]{64}")) {
            throw new IllegalStateException("规则库 SHA-256 格式异常，已拒绝更新");
        }
        String localSha = prefs.getString(KEY_RULE_SHA, "");
        if (!force && remoteSha.equals(localSha)) {
            prefs.edit().putLong(KEY_RULE_UPDATED, System.currentTimeMillis()).apply();
            return new UpdateResult(false, 0, 0, "规则库已是最新");
        }

        byte[] data = fetchBytes(GEOSITE_URL, MAX_GEOSITE_BYTES);
        String actualSha = sha256Hex(data);
        if (!remoteSha.equals(actualSha)) {
            throw new IllegalStateException("规则库 SHA-256 校验失败");
        }

        TreeSet<String> direct = new TreeSet<>();
        TreeSet<String> proxy = new TreeSet<>();
        parseGeosite(data, direct, proxy);

        if (direct.isEmpty()) {
            throw new IllegalStateException("geosite.dat 解析结果为空");
        }

        File cacheDir = ctx.getCacheDir();
        File directFile = new File(cacheDir, "cn_direct.txt");
        File proxyFile = new File(cacheDir, "proxy_domains.txt");
        writeList(directFile, "# Exported from xuanmojinxue/kite-rules-dat (CN + MERGED-*)", direct);
        writeList(proxyFile, "# Exported from xuanmojinxue/kite-rules-dat (PROXY)", proxy);

        String verDir;
        try {
            String rulesDir = KiteCtl.RULES_DIR;
            String ver = remoteSha.substring(0, 16);
            verDir = rulesDir + "/versions/" + ver;
            String cmd = "set -e; "
                    + "mkdir -p " + verDir + " && "
                    + "cp " + directFile.getAbsolutePath() + " " + verDir + "/cn_direct.txt && "
                    + "cp " + proxyFile.getAbsolutePath() + " " + verDir + "/proxy_domains.txt && "
                    + "chmod 644 " + verDir + "/cn_direct.txt " + verDir + "/proxy_domains.txt && "
                    + "test -s " + verDir + "/cn_direct.txt && "
                    + "ln -sfn versions/" + ver + " " + rulesDir + "/current && "
                    + "ln -sfn " + verDir + "/cn_direct.txt " + rulesDir + "/cn_direct.txt && "
                    + "ln -sfn " + verDir + "/proxy_domains.txt " + rulesDir + "/proxy_domains.txt && "
                    + "ls -1dt " + rulesDir + "/versions/* 2>/dev/null | tail -n +3 | xargs rm -rf 2>/dev/null || true";
            KiteCtl.execSuChecked(cmd);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            directFile.delete();
            //noinspection ResultOfMethodCallIgnored
            proxyFile.delete();
        }

        // Reload daemon using the exact immutable version directory so both files match one snapshot.
        boolean reloaded = KiteCtl.hotReloadWithRulesDir(verDir);
        prefs.edit()
                .putString(KEY_RULE_SHA, remoteSha)
                .putLong(KEY_RULE_UPDATED, System.currentTimeMillis())
                .apply();
        return new UpdateResult(true, direct.size(), proxy.size(),
                "已更新规则库：直连 " + direct.size() + " / 代理 " + proxy.size()
                        + (reloaded ? "（已热重载）" : "（下次启动生效）"));
    }

    private static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static void writeList(File out, String header, TreeSet<String> items) throws Exception {
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8))) {
            bw.write(header);
            bw.newLine();
            for (String s : items) {
                bw.write(s);
                bw.newLine();
            }
        }
    }

    private static String fetchText(String url, int maxBytes) throws Exception {
        return new String(fetchBytes(url, maxBytes), StandardCharsets.UTF_8);
    }

    private static byte[] fetchBytes(String urlStr, int maxBytes) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent", "KiteNextApp/0.9");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IllegalStateException("HTTP " + code);
            }
            long cl = conn.getContentLengthLong();
            if (cl > maxBytes) {
                throw new IllegalStateException("响应体超过大小上限: " + cl);
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) {
                        throw new IllegalStateException("下载内容超过大小上限");
                    }
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static void parseGeosite(byte[] data, TreeSet<String> directOut, TreeSet<String> proxyOut) {
        int pos = 0;
        int end = data.length;
        long[] tmp = new long[2];
        while (pos < end) {
            if (!readVarint(data, pos, end, tmp)) break;
            long tag = tmp[0];
            pos = (int) tmp[1];
            int fnum = (int) (tag >>> 3);
            int wtype = (int) (tag & 7);
            if (wtype == 2) {
                if (!readVarint(data, pos, end, tmp)) break;
                int len = (int) tmp[0];
                pos = (int) tmp[1];
                if (len < 0 || len > end - pos) break;
                if (fnum == 1) {
                    parseOneSite(data, pos, pos + len, directOut, proxyOut);
                }
                pos += len;
            } else {
                pos = skipField(data, pos, end, wtype);
                if (pos < 0) break;
            }
        }
    }

    private static void parseOneSite(byte[] data, int start, int end,
                                     TreeSet<String> directOut, TreeSet<String> proxyOut) {
        int pos = start;
        long[] tmp = new long[2];
        String code = null;
        while (pos < end) {
            if (!readVarint(data, pos, end, tmp)) break;
            long tag = tmp[0];
            pos = (int) tmp[1];
            int fnum = (int) (tag >>> 3);
            int wtype = (int) (tag & 7);
            if (wtype == 2) {
                if (!readVarint(data, pos, end, tmp)) break;
                int len = (int) tmp[0];
                pos = (int) tmp[1];
                if (len < 0 || len > end - pos) break;
                if (fnum == 1) {
                    code = new String(data, pos, len, StandardCharsets.UTF_8).toUpperCase();
                } else if (fnum == 2 && code != null) {
                    boolean wantDirect = DIRECT_CATS.contains(code);
                    boolean wantProxy = PROXY_CATS.contains(code);
                    if (wantDirect || wantProxy) {
                        String dom = parseDomainEntry(data, pos, pos + len);
                        if (dom != null) {
                            if (wantDirect) directOut.add(dom);
                            if (wantProxy) proxyOut.add(dom);
                        }
                    }
                }
                pos += len;
            } else {
                pos = skipField(data, pos, end, wtype);
                if (pos < 0) break;
            }
        }
    }

    private static String parseDomainEntry(byte[] data, int start, int end) {
        int pos = start;
        long[] tmp = new long[2];
        int dtype = 0;
        String val = null;
        while (pos < end) {
            if (!readVarint(data, pos, end, tmp)) break;
            long tag = tmp[0];
            pos = (int) tmp[1];
            int fnum = (int) (tag >>> 3);
            int wtype = (int) (tag & 7);
            if (wtype == 0) {
                if (!readVarint(data, pos, end, tmp)) break;
                if (fnum == 1) dtype = (int) tmp[0];
                pos = (int) tmp[1];
            } else if (wtype == 2) {
                if (!readVarint(data, pos, end, tmp)) break;
                int len = (int) tmp[0];
                pos = (int) tmp[1];
                if (len < 0 || len > end - pos) break;
                if (fnum == 2) {
                    val = new String(data, pos, len, StandardCharsets.UTF_8).trim().toLowerCase();
                    while (val.endsWith(".")) {
                        val = val.substring(0, val.length() - 1);
                    }
                }
                pos += len;
            } else {
                pos = skipField(data, pos, end, wtype);
                if (pos < 0) break;
            }
        }
        if ((dtype == 2 || dtype == 3) && val != null && !val.isEmpty()) {
            return val;
        }
        return null;
    }

    private static boolean readVarint(byte[] data, int pos, int end, long[] out) {
        long val = 0;
        int shift = 0;
        while (pos < end && shift < 64) {
            int b = data[pos++] & 0xFF;
            val |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                out[0] = val;
                out[1] = pos;
                return true;
            }
            shift += 7;
        }
        return false;
    }

    private static int skipField(byte[] data, int pos, int end, int wtype) {
        long[] tmp = new long[2];
        switch (wtype) {
            case 0:
                return readVarint(data, pos, end, tmp) ? (int) tmp[1] : -1;
            case 1:
                return pos + 8 <= end ? pos + 8 : -1;
            case 5:
                return pos + 4 <= end ? pos + 4 : -1;
            default:
                return -1;
        }
    }
}
