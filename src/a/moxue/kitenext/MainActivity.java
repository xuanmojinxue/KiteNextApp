package a.moxue.kitenext;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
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
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String BASE_DIR = "/data/adb/kite-next";
    private static final String BIN_PATH = BASE_DIR + "/bin/kite-next";
    private static final String BPF_PATH = BASE_DIR + "/bin/kite-ebpf";
    private static final String CFG_PATH = BASE_DIR + "/kite.toml";
    private static final String LOG_PATH = BASE_DIR + "/kite-next.log";
    private static final String PID_PATH = BASE_DIR + "/kite-next.pid";
    private static final String SOCK_PATH = BASE_DIR + "/run/ctl.sock";
    private static final String PREFS = "kitenext_prefs";
    private static final String KEY_SUB_URL = "sub_url";
    private static final String KEY_MODE = "routing_mode";
    private static final String KEY_AUTO_PROBE = "auto_probe";
    private static final String KEY_AUTO_SUB = "auto_sub";
    private static final String KEY_LAST_SYNC = "last_sub_sync_ms";
    private static final long AUTO_SYNC_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final long AUTO_RULE_INTERVAL_MS = 24L * 60L * 60L * 1000L;
    private static final String KEY_SKIP_UIDS = "skip_uids";

    // Dynamic theme colors (auto follows system Day/Night)
    private boolean isDark;
    private int BG;
    private int SURFACE;
    private int SURFACE_ALT;
    private int BORDER;
    private int TEXT;
    private int MUTED;
    private int BLUE;
    private int BLUE_SOFT;
    private int GREEN;
    private int GREEN_SOFT;
    private int GREEN_HALO;
    private int GREEN_HALO_BORDER;
    private int YELLOW;
    private int RED;
    private int RED_SOFT;
    private int HALO;
    private int HALO_BORDER;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private boolean isRunning = false;
    private boolean isForeground = false;
    private String currentMode = "rule";
    private String activeNode = null;
    private Set<String> skipUids = new HashSet<>();

    private final Runnable pollTask = new PollTask(this);

    private FrameLayout contentHost;
    private View homePage;
    private View nodesPage;
    private View appsPage;
    private View logsPage;
    private TextView[] navItems = new TextView[4];
    private ImageView[] navIcons = new ImageView[4];

    // Home widgets
    private FrameLayout powerHalo;
    private FrameLayout powerRing;
    private ImageView powerIcon;
    private TextView powerTitle;
    private TextView powerSubtitle;
    private TextView[] modeBtns = new TextView[3];
    private final String[] modeKeys = {"rule", "global", "direct"};
    private TextView metricNode;
    private TextView metricConns;
    private TextView metricTraffic;
    private TextView metricPort;

    // Nodes widgets
    private TextView subSummaryTitle;
    private TextView subSummaryMeta;
    private TextView[] nodeFilterBtns = new TextView[3];
    private final String[] nodeFilterKeys = {"all", "reality", "hy2"};
    private String nodeFilter = "all";
    private LinearLayout nodeListContainer;
    private TextView nodesHint;
    private List<NodeRow> lastNodes = new ArrayList<>();

    // Apps widgets
    private EditText appSearch;
    private LinearLayout appListContainer;
    private TextView appsHint;
    private List<AppRow> allApps = new ArrayList<>();
    private boolean appsLoaded = false;

    // Logs widgets
    private TextView logView;

    private static final class PollTask implements Runnable {
        private final MainActivity owner;
        PollTask(MainActivity owner) {
            this.owner = owner;
        }
        @Override
        public void run() {
            if (!owner.isForeground) return;
            owner.refreshStatus(true);
            owner.uiHandler.postDelayed(this, owner.isRunning ? 2000 : 4000);
        }
    }

    private static final class AppFilterWatcher implements TextWatcher {
        private final MainActivity owner;
        AppFilterWatcher(MainActivity owner) {
            this.owner = owner;
        }
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            owner.renderApps(s == null ? "" : s.toString());
        }
        @Override
        public void afterTextChanged(Editable s) {}
    }

    private static final class NodeRow {
        final String name;
        final String latency;
        final boolean ok;
        final int ms;

        NodeRow(String name, String latency, boolean ok, int ms) {
            this.name = name;
            this.latency = latency;
            this.ok = ok;
            this.ms = ms;
        }
    }

    private static final class AppRow {
        final int uid;
        final String label;
        final String pkg;

        AppRow(int uid, String label, String pkg) {
            this.uid = uid;
            this.label = label;
            this.pkg = pkg;
        }
    }

    private void initTheme() {
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        isDark = night == Configuration.UI_MODE_NIGHT_YES;
        if (isDark) {
            BG = 0xFF0D1117;
            SURFACE = 0xFF161B22;
            SURFACE_ALT = 0xFF1F2630;
            BORDER = 0xFF2B3442;
            TEXT = 0xFFE6EDF3;
            MUTED = 0xFF8B949E;
            BLUE = 0xFF3B82F6;
            BLUE_SOFT = 0xFF1A2940;
            GREEN = 0xFF22C55E;
            GREEN_SOFT = 0xFF102418;
            GREEN_HALO = 0x1F22C55E;
            GREEN_HALO_BORDER = 0x5522C55E;
            YELLOW = 0xFFF59E0B;
            RED = 0xFFF85149;
            RED_SOFT = 0xFF3A1F21;
            HALO = 0xFF131922;
            HALO_BORDER = 0xFF212B38;
        } else {
            BG = 0xFFF4F6FA;
            SURFACE = 0xFFFFFFFF;
            SURFACE_ALT = 0xFFEEF2F7;
            BORDER = 0xFFE2E8F0;
            TEXT = 0xFF0F172A;
            MUTED = 0xFF64748B;
            BLUE = 0xFF2563EB;
            BLUE_SOFT = 0xFFDBEAFE;
            GREEN = 0xFF16A34A;
            GREEN_SOFT = 0xFFDCFCE7;
            GREEN_HALO = 0x2216A34A;
            GREEN_HALO_BORDER = 0x6616A34A;
            YELLOW = 0xFFD97706;
            RED = 0xFFDC2626;
            RED_SOFT = 0xFFFEE2E2;
            HALO = 0xFFEBF0F7;
            HALO_BORDER = 0xFFD7E0EC;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initTheme();
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        currentMode = prefs.getString(KEY_MODE, "rule");
        skipUids = new HashSet<>(prefs.getStringSet(KEY_SKIP_UIDS, new HashSet<>()));

        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(SURFACE);
        if (!isDark) {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        setContentView(buildRoot());
        updateModeButtons();
        switchTab(0);
        refreshStatus(false);
        refreshLogs();
        maybeAutoSyncSub();
        maybeAutoUpdateRules();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        uiHandler.removeCallbacks(pollTask);
        uiHandler.post(pollTask);
    }

    @Override
    protected void onPause() {
        isForeground = false;
        uiHandler.removeCallbacks(pollTask);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(pollTask);
        bg.shutdownNow();
        super.onDestroy();
    }

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // Top App Bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(16), dp(20), dp(12));

        TextView brand = new TextView(this);
        brand.setText("KiteNext");
        brand.setTextColor(TEXT);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(brand, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = new TextView(this);
        pill.setText("eBPF · 6.4KB");
        pill.setTextColor(BLUE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(roundRect(BLUE_SOFT, dp(99), 0, 0));
        bar.addView(pill);
        root.addView(bar);

        // Page Host
        contentHost = new FrameLayout(this);
        homePage = buildHomePage();
        nodesPage = buildNodesPage();
        appsPage = buildAppsPage();
        logsPage = buildLogsPage();
        contentHost.addView(homePage);
        contentHost.addView(nodesPage);
        contentHost.addView(appsPage);
        contentHost.addView(logsPage);
        root.addView(contentHost, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Navigation Bar
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        root.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(SURFACE);
        nav.setPadding(0, dp(8), 0, dp(10));
        String[] labels = {"首页", "节点", "分流", "日志"};
        int[] icons = {
                R.drawable.ic_tab_home,
                R.drawable.ic_tab_nodes,
                R.drawable.ic_tab_apps,
                R.drawable.ic_tab_logs
        };
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(6), 0, dp(4));
            tab.setOnClickListener(v -> switchTab(idx));

            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            navIcons[i] = iv;
            tab.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView item = new TextView(this);
            item.setText(labels[i]);
            item.setGravity(Gravity.CENTER);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            item.setPadding(0, dp(3), 0, 0);
            navItems[i] = item;
            tab.addView(item);

            nav.addView(tab, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav);
        return root;
    }

    private View buildHomePage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        p.setPadding(dp(20), dp(14), dp(20), dp(20));
        sv.addView(p);

        // Hero Power Button with outer halo
        powerHalo = new FrameLayout(this);
        powerHalo.setBackground(circle(HALO, dp(1), HALO_BORDER));
        LinearLayout.LayoutParams haloLp = new LinearLayout.LayoutParams(dp(180), dp(180));
        haloLp.topMargin = dp(8);
        p.addView(powerHalo, haloLp);

        powerRing = new FrameLayout(this);
        powerRing.setBackground(circle(SURFACE, dp(2), BORDER));
        powerRing.setClickable(true);
        powerRing.setFocusable(true);
        powerRing.setOnClickListener(v -> togglePower());

        powerIcon = new ImageView(this);
        powerIcon.setImageResource(R.drawable.ic_power);
        powerIcon.setColorFilter(MUTED, PorterDuff.Mode.SRC_IN);
        powerRing.addView(powerIcon, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        powerHalo.addView(powerRing, new FrameLayout.LayoutParams(dp(146), dp(146), Gravity.CENTER));

        powerTitle = new TextView(this);
        powerTitle.setText("点击启动");
        powerTitle.setTextColor(TEXT);
        powerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        powerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        powerTitle.setPadding(0, dp(16), 0, dp(4));
        p.addView(powerTitle);

        powerSubtitle = new TextView(this);
        powerSubtitle.setText("Root 透明代理 · 无 VPN 钥匙图标");
        powerSubtitle.setTextColor(MUTED);
        powerSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        p.addView(powerSubtitle);

        // Routing Mode Segmented Control (Rule / Global / Direct)
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(roundRect(SURFACE_ALT, dp(12), dp(1), BORDER));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = dp(20);
        String[] modeLabels = {"规则分流", "全局代理", "全部直连"};
        for (int i = 0; i < 3; i++) {
            final String key = modeKeys[i];
            TextView tv = new TextView(this);
            tv.setText(modeLabels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tv.setPadding(0, dp(9), 0, dp(9));
            tv.setOnClickListener(v -> setRoutingMode(key));
            modeBtns[i] = tv;
            seg.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        p.addView(seg, segLp);

        // Metrics 2x2 Grid
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gridLp.topMargin = dp(18);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        metricNode = addMetricCard(row1, "当前节点", "未测速", 0, dp(6));
        metricConns = addMetricCard(row1, "活跃连接", "—", dp(6), 0);
        grid.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(12);
        metricTraffic = addMetricCard(row2, "累计流量", "—", 0, dp(6));
        metricPort = addMetricCard(row2, "端口 / 代次", "—", dp(6), 0);
        grid.addView(row2, r2Lp);
        p.addView(grid, gridLp);

        // Quick Actions Row
        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(16);
        Button probeBtn = makeBtn("一键测速", SURFACE_ALT, TEXT, true);
        Button nodesBtn = makeBtn("管理订阅", BLUE, Color.WHITE, false);
        probeBtn.setOnClickListener(v -> {
            switchTab(1);
            probeNodes();
        });
        nodesBtn.setOnClickListener(v -> switchTab(1));
        quick.addView(probeBtn, weightLp(0, dp(6)));
        quick.addView(nodesBtn, weightLp(dp(6), 0));
        p.addView(quick, qLp);

        return sv;
    }

    private TextView addMetricCard(LinearLayout row, String label, String value, int left, int right) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundRect(SURFACE, dp(14), dp(1), BORDER));

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(MUTED);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        card.addView(k);

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(TEXT);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setSingleLine(true);
        v.setPadding(0, dp(6), 0, 0);
        card.addView(v);

        row.addView(card, weightLp(left, right));
        return v;
    }

    private View buildNodesPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(p);

        // Compact Subscription Summary Card (replaces raw inline EditText)
        LinearLayout subCard = new LinearLayout(this);
        subCard.setOrientation(LinearLayout.VERTICAL);
        subCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        subCard.setBackground(roundRect(SURFACE, dp(14), dp(1), BORDER));

        LinearLayout subTop = new LinearLayout(this);
        subTop.setOrientation(LinearLayout.HORIZONTAL);
        subTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout subText = new LinearLayout(this);
        subText.setOrientation(LinearLayout.VERTICAL);
        subSummaryTitle = new TextView(this);
        subSummaryTitle.setTextColor(TEXT);
        subSummaryTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        subSummaryTitle.setTypeface(Typeface.DEFAULT_BOLD);
        subText.addView(subSummaryTitle);

        subSummaryMeta = new TextView(this);
        subSummaryMeta.setTextColor(MUTED);
        subSummaryMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        subSummaryMeta.setPadding(0, dp(3), 0, 0);
        subText.addView(subSummaryMeta);
        subTop.addView(subText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button editSubBtn = makeBtn("编辑", SURFACE_ALT, TEXT, true);
        editSubBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        editSubBtn.setOnClickListener(v -> showSubDialog());
        subTop.addView(editSubBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        subCard.addView(subTop);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(12), 0, 0);
        Button syncBtn = makeBtn("更新订阅", BLUE, Color.WHITE, false);
        Button probeBtn = makeBtn("一键测速", SURFACE_ALT, TEXT, true);
        syncBtn.setOnClickListener(v -> {
            String saved = prefs.getString(KEY_SUB_URL, "").trim();
            if (saved.startsWith("https://")) {
                syncSubUrl(saved, true);
            } else {
                showSubDialog();
            }
        });
        probeBtn.setOnClickListener(v -> probeNodes());
        btns.addView(syncBtn, weightLp(0, dp(6)));
        btns.addView(probeBtn, weightLp(dp(6), 0));
        subCard.addView(btns);
        p.addView(subCard);
        refreshSubSummary();

        // Automation toggles card
        LinearLayout optCard = new LinearLayout(this);
        optCard.setOrientation(LinearLayout.VERTICAL);
        optCard.setPadding(dp(14), dp(8), dp(14), dp(8));
        optCard.setBackground(roundRect(SURFACE, dp(14), dp(1), BORDER));
        LinearLayout.LayoutParams optLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        optLp.topMargin = dp(10);
        addSwitchRow(optCard, "启动时自动测速选最快", KEY_AUTO_PROBE, true);
        addSwitchRow(optCard, "定期自动同步订阅 (6h)", KEY_AUTO_SUB, false);
        addSwitchRow(optCard, "自动更新规则库 (kite-rules-dat)", RuleUpdater.KEY_AUTO_RULES, true);
        p.addView(optCard, optLp);

        // Protocol Filter Bar (All / Reality / Hy2)
        LinearLayout filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.HORIZONTAL);
        filterBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        filterBar.setBackground(roundRect(SURFACE_ALT, dp(10), dp(1), BORDER));
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fbLp.topMargin = dp(12);
        String[] flabels = {"全部节点", "VLESS Reality", "Hysteria2"};
        for (int i = 0; i < 3; i++) {
            final String fk = nodeFilterKeys[i];
            TextView tv = new TextView(this);
            tv.setText(flabels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tv.setPadding(0, dp(7), 0, dp(7));
            tv.setOnClickListener(v -> {
                nodeFilter = fk;
                updateNodeFilterButtons();
                renderNodes();
            });
            nodeFilterBtns[i] = tv;
            filterBar.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        p.addView(filterBar, fbLp);
        updateNodeFilterButtons();

        nodesHint = new TextView(this);
        nodesHint.setText("点击「更新订阅」或「编辑」添加订阅地址");
        nodesHint.setTextColor(MUTED);
        nodesHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        nodesHint.setPadding(dp(4), dp(12), dp(4), dp(8));
        p.addView(nodesHint);

        nodeListContainer = new LinearLayout(this);
        nodeListContainer.setOrientation(LinearLayout.VERTICAL);
        p.addView(nodeListContainer);

        return sv;
    }

    private void refreshSubSummary() {
        if (subSummaryTitle == null || subSummaryMeta == null) return;
        String url = prefs.getString(KEY_SUB_URL, "").trim();
        if (url.isEmpty()) {
            subSummaryTitle.setText("尚未添加订阅");
            subSummaryMeta.setText("点击右侧「编辑」或自动从剪贴板导入");
            return;
        }
        String host = url.replaceFirst("^https://", "").split("/")[0];
        subSummaryTitle.setText("订阅 · " + host);
        long last = prefs.getLong(KEY_LAST_SYNC, 0L);
        String timeStr = last == 0L ? "尚未同步" : ("更新于 " + formatRelativeTime(last));
        String cntStr = lastNodes.isEmpty() ? "" : (lastNodes.size() + " 个节点 · ");
        subSummaryMeta.setText(cntStr + timeStr);
    }

    private String formatRelativeTime(long tsMs) {
        long diffSec = Math.max(0, (System.currentTimeMillis() - tsMs) / 1000);
        if (diffSec < 60) return "刚刚";
        if (diffSec < 3600) return (diffSec / 60) + " 分钟前";
        if (diffSec < 86400) return (diffSec / 3600) + " 小时前";
        return (diffSec / 86400) + " 天前";
    }

    private void updateNodeFilterButtons() {
        for (int i = 0; i < 3; i++) {
            boolean active = nodeFilterKeys[i].equals(nodeFilter);
            nodeFilterBtns[i].setTextColor(active ? BLUE : MUTED);
            nodeFilterBtns[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            nodeFilterBtns[i].setBackground(active ? roundRect(SURFACE, dp(8), dp(1), BORDER) : null);
        }
    }

    private String readClipboardHttpsUrl() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            if (text == null) return null;
            String s = text.toString().trim();
            return s.startsWith("https://") ? s : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void showSubDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setHint("粘贴 https:// 订阅链接");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        input.setSingleLine(false);
        input.setMaxLines(3);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(SURFACE_ALT, dp(10), dp(1), BORDER));

        String existing = prefs.getString(KEY_SUB_URL, "").trim();
        String clipUrl = readClipboardHttpsUrl();
        if (!existing.isEmpty()) {
            input.setText(existing);
        } else if (clipUrl != null) {
            input.setText(clipUrl);
            toast("已自动填入剪贴板中的订阅链接");
        }
        box.addView(input);

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(0, dp(10), 0, 0);
        Button pasteBtn = makeBtn("从剪贴板粘贴", SURFACE_ALT, BLUE, true);
        Button clearBtn = makeBtn("清空", SURFACE_ALT, MUTED, true);
        pasteBtn.setOnClickListener(v -> {
            String u = readClipboardHttpsUrl();
            if (u != null) {
                input.setText(u);
                input.setSelection(u.length());
            } else {
                toast("剪贴板中没有 https:// 链接");
            }
        });
        clearBtn.setOnClickListener(v -> input.setText(""));
        tools.addView(pasteBtn, weightLp(0, dp(6)));
        tools.addView(clearBtn, weightLp(dp(6), 0));
        box.addView(tools);

        new AlertDialog.Builder(this)
                .setTitle("管理订阅")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并同步", (d, w) -> {
                    String u = input.getText().toString().trim();
                    if (!u.startsWith("https://")) {
                        toast("请输入有效的 https:// 订阅地址");
                        return;
                    }
                    syncSubUrl(u, true);
                })
                .show();
    }

    private void addSwitchRow(LinearLayout parent, String title, String prefKey, boolean defVal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(prefKey, defVal));
        sw.setOnCheckedChangeListener((b, checked) -> prefs.edit().putBoolean(prefKey, checked).apply());
        row.addView(sw);
        parent.addView(row);
    }

    private View buildAppsPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), dp(12));

        appSearch = new EditText(this);
        appSearch.setHint("搜索应用名或包名（勾选 = 绕过代理直连）");
        appSearch.setHintTextColor(MUTED);
        appSearch.setTextColor(TEXT);
        appSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        appSearch.setSingleLine(true);
        appSearch.setPadding(dp(12), dp(10), dp(12), dp(10));
        appSearch.setBackground(roundRect(SURFACE, dp(12), dp(1), BORDER));
        appSearch.addTextChangedListener(new AppFilterWatcher(this));
        p.addView(appSearch);

        appsHint = new TextView(this);
        appsHint.setText("正在读取已安装应用...");
        appsHint.setTextColor(MUTED);
        appsHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        appsHint.setPadding(dp(4), dp(10), dp(4), dp(6));

        LinearLayout ruleBar = new LinearLayout(this);
        ruleBar.setOrientation(LinearLayout.HORIZONTAL);
        ruleBar.setGravity(Gravity.CENTER_VERTICAL);
        ruleBar.addView(appsHint, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button updateRulesBtn = makeBtn("更新规则库", SURFACE_ALT, BLUE, true);
        updateRulesBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        updateRulesBtn.setOnClickListener(v -> updateRulesNow(true));
        ruleBar.addView(updateRulesBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        p.addView(ruleBar);

        ScrollView sv = new ScrollView(this);
        appListContainer = new LinearLayout(this);
        appListContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(appListContainer);
        p.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    private View buildLogsPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        Button refreshBtn = makeBtn("刷新日志", SURFACE_ALT, TEXT, true);
        Button detachBtn = makeBtn("紧急 Detach", RED_SOFT, RED, false);
        refreshBtn.setOnClickListener(v -> refreshLogs());
        detachBtn.setOnClickListener(v -> runDetach());
        top.addView(refreshBtn, weightLp(0, dp(6)));
        top.addView(detachBtn, weightLp(dp(6), 0));
        p.addView(top);

        ScrollView sv = new ScrollView(this);
        sv.setBackground(roundRect(SURFACE, dp(14), dp(1), BORDER));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = dp(12);
        sv.setPadding(dp(12), dp(12), dp(12), dp(12));

        logView = new TextView(this);
        logView.setTextColor(isDark ? 0xFFC9D1D9 : 0xFF334155);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logView.setTextIsSelectable(true);
        logView.setText("暂无日志");
        sv.addView(logView);
        p.addView(sv, svLp);

        return p;
    }

    private void switchTab(int idx) {
        homePage.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        nodesPage.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        appsPage.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        logsPage.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);
        if (idx == 2 && !appsLoaded) {
            appsLoaded = true;
            loadInstalledApps();
        }
        for (int i = 0; i < 4; i++) {
            int color = i == idx ? BLUE : MUTED;
            navItems[i].setTextColor(color);
            navItems[i].setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            navIcons[i].setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
    }

    private void updateModeButtons() {
        for (int i = 0; i < 3; i++) {
            boolean active = modeKeys[i].equals(currentMode);
            modeBtns[i].setTextColor(active ? BLUE : MUTED);
            modeBtns[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            modeBtns[i].setBackground(active ? roundRect(SURFACE, dp(9), dp(1), BORDER) : null);
        }
    }

    private void setRoutingMode(String mode) {
        currentMode = mode;
        prefs.edit().putString(KEY_MODE, mode).apply();
        updateModeButtons();
        if (!isRunning) return;
        bg.execute(() -> {
            JSONObject resp = sendUdsCommand("{\"cmd\":\"set_mode\",\"mode\":\"" + mode + "\"}");
            if (resp != null && resp.optBoolean("ok", false)) {
                toast("已切换为 " + ("global".equals(mode) ? "全局代理" : ("direct".equals(mode) ? "全部直连" : "规则分流")));
            }
        });
    }

    private void togglePower() {
        powerTitle.setText(isRunning ? "正在停止..." : "正在启动...");
        powerRing.setEnabled(false);
        bg.execute(() -> {
            try {
                if (isRunning) {
                    execSu("if [ -f " + PID_PATH + " ]; then kill -TERM $(cat " + PID_PATH
                            + ") 2>/dev/null || true; rm -f " + PID_PATH + "; fi; sleep 0.5");
                    toast("已停止并卸载 eBPF");
                } else {
                    installAssets();
                    int selfUid = getApplicationInfo().uid;
                    StringBuilder skipArgs = new StringBuilder();
                    skipArgs.append(" --skip-uid ").append(selfUid);
                    for (String u : skipUids) {
                        if (u.matches("\\d+") && !u.equals(String.valueOf(selfUid))) {
                            skipArgs.append(" --skip-uid ").append(u);
                        }
                    }
                    String cmd = "if [ -f " + PID_PATH + " ]; then kill -TERM $(cat " + PID_PATH
                            + ") 2>/dev/null || true; sleep 0.2; fi; "
                            + "rm -f " + LOG_PATH + "; "
                            + "nohup " + BIN_PATH + " m1-test --bpf " + BPF_PATH
                            + " --config " + CFG_PATH + skipArgs
                            + " >" + LOG_PATH + " 2>&1 </dev/null & echo $! > " + PID_PATH + "; sleep 1";
                    execSu(cmd);
                    if (!"rule".equals(currentMode)) {
                        sendUdsCommand("{\"cmd\":\"set_mode\",\"mode\":\"" + currentMode + "\"}");
                    }
                    toast("KiteNext 已启动");
                    if (prefs.getBoolean(KEY_AUTO_PROBE, true)) {
                        probeNodes();
                    }
                }
            } catch (Exception e) {
                toast("失败: " + e.getMessage());
            }
            runOnUiThread(() -> powerRing.setEnabled(true));
            refreshStatus(false);
            refreshLogs();
        });
    }

    private void maybeAutoUpdateRules() {
        if (!prefs.getBoolean(RuleUpdater.KEY_AUTO_RULES, true)) return;
        long last = prefs.getLong(RuleUpdater.KEY_RULE_UPDATED, 0L);
        if (System.currentTimeMillis() - last < AUTO_RULE_INTERVAL_MS) return;
        updateRulesNow(false);
    }

    private void updateRulesNow(boolean force) {
        if (force) toast("正在检查 kite-rules-dat 更新...");
        bg.execute(() -> {
            try {
                RuleUpdater.UpdateResult res = RuleUpdater.checkAndUpdate(this, prefs, force);
                if (force || res.updated) {
                    toast(res.message);
                }
            } catch (Exception e) {
                if (force) {
                    toast("规则更新失败: " + e.getMessage());
                }
            }
        });
    }

    private void maybeAutoSyncSub() {
        if (!prefs.getBoolean(KEY_AUTO_SUB, false)) return;
        String url = prefs.getString(KEY_SUB_URL, "").trim();
        if (!url.startsWith("https://")) return;
        long last = prefs.getLong(KEY_LAST_SYNC, 0L);
        if (System.currentTimeMillis() - last < AUTO_SYNC_INTERVAL_MS) return;
        syncSubUrl(url, false);
    }

    private void syncSubUrl(String url, boolean autoProbeAfter) {
        prefs.edit().putString(KEY_SUB_URL, url).apply();
        runOnUiThread(() -> {
            refreshSubSummary();
            nodesHint.setText("正在拉取订阅...");
        });
        bg.execute(() -> {
            try {
                installAssets();
                String safe = url.replace("'", "'\\''");
                String out = execSu(BIN_PATH + " sync-sub --url '" + safe + "' --out " + CFG_PATH + " 2>&1");
                prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply();
                runOnUiThread(() -> {
                    nodesHint.setText(out);
                    refreshSubSummary();
                });
                toast("同步完成");
                if (autoProbeAfter) {
                    probeNodes();
                }
            } catch (Exception e) {
                runOnUiThread(() -> nodesHint.setText("同步失败: " + e.getMessage()));
            }
        });
    }

    private void probeNodes() {
        runOnUiThread(() -> nodesHint.setText("正在并发测速..."));
        bg.execute(() -> {
            try {
                installAssets();
                String out = execSu(BIN_PATH + " probe-nodes --config " + CFG_PATH + " --timeout 6 2>&1");
                List<NodeRow> rows = new ArrayList<>();
                for (String line : out.split("\n")) {
                    String t = line.trim();
                    if (t.isEmpty()) continue;
                    int lastSpace = t.lastIndexOf(' ');
                    if (lastSpace > 0) {
                        String name = t.substring(0, lastSpace).trim();
                        String lat = t.substring(lastSpace + 1).trim();
                        boolean ok = lat.endsWith("ms");
                        int ms = 9999;
                        if (ok) {
                            try {
                                ms = Integer.parseInt(lat.replace("ms", ""));
                            } catch (Exception ignored) {
                            }
                        }
                        rows.add(new NodeRow(name, lat, ok, ms));
                    }
                }
                runOnUiThread(() -> {
                    lastNodes = rows;
                    refreshSubSummary();
                    renderNodes();
                    if (!rows.isEmpty() && rows.get(0).ok && activeNode == null) {
                        metricNode.setText(rows.get(0).name);
                        metricNode.setTextColor(GREEN);
                    }
                    nodesHint.setText("共探测 " + rows.size() + " 个节点（点击切换）");
                });
            } catch (Exception e) {
                runOnUiThread(() -> nodesHint.setText("测速失败: " + e.getMessage()));
            }
        });
    }

    private void renderNodes() {
        nodeListContainer.removeAllViews();
        int shown = 0;
        for (int i = 0; i < lastNodes.size(); i++) {
            NodeRow row = lastNodes.get(i);
            boolean isHy2 = row.name.toLowerCase(Locale.ROOT).contains("hy2");
            if ("reality".equals(nodeFilter) && isHy2) continue;
            if ("hy2".equals(nodeFilter) && !isHy2) continue;
            shown++;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(13), dp(14), dp(13));
            boolean isBest = i == 0 && row.ok;
            boolean isActive = activeNode != null && activeNode.equals(row.name);
            card.setBackground(roundRect(
                    isActive ? GREEN_SOFT : SURFACE,
                    dp(12),
                    dp(isActive ? 2 : 1),
                    isActive ? GREEN : (isBest ? 0xFF86EFAC : BORDER)));
            card.setOnClickListener(v -> selectNode(row.name));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText((isActive ? "● " : (isBest ? "★ " : "")) + row.name);
            name.setTextColor(TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            info.addView(name);

            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            metaRow.setPadding(0, dp(4), 0, 0);

            TextView protoPill = new TextView(this);
            protoPill.setText(isHy2 ? "HY2" : "REALITY");
            protoPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            protoPill.setTypeface(Typeface.DEFAULT_BOLD);
            protoPill.setTextColor(isHy2 ? YELLOW : BLUE);
            protoPill.setPadding(dp(6), dp(2), dp(6), dp(2));
            protoPill.setBackground(roundRect(isHy2 ? (isDark ? 0xFF33270F : 0xFFFEF3C7) : BLUE_SOFT, dp(4), 0, 0));
            metaRow.addView(protoPill);

            TextView proto = new TextView(this);
            proto.setText(isActive ? "  当前使用" : "  点击切换");
            proto.setTextColor(isActive ? GREEN : MUTED);
            proto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            metaRow.addView(proto);
            info.addView(metaRow);
            card.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(this);
            badge.setText(row.ok ? row.latency : "超时");
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(!row.ok ? RED : (row.ms < 800 ? GREEN : YELLOW));
            card.addView(badge);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            nodeListContainer.addView(card, lp);
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(lastNodes.isEmpty() ? "暂无节点，点击上方「编辑」粘贴订阅链接" : "该协议筛选下暂无节点");
            empty.setTextColor(MUTED);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(28), 0, dp(28));
            nodeListContainer.addView(empty);
        }
    }

    private void selectNode(String name) {
        if (!isRunning) {
            toast("请先启动 KiteNext 后切换节点");
            return;
        }
        bg.execute(() -> {
            JSONObject payload = new JSONObject();
            try {
                payload.put("cmd", "select_node");
                payload.put("name", name);
            } catch (Exception ignored) {
                return;
            }
            JSONObject resp = sendUdsCommand(payload.toString());
            if (resp != null && resp.optBoolean("ok", false)) {
                String sel = resp.optString("active_node", name);
                runOnUiThread(() -> {
                    activeNode = sel;
                    metricNode.setText(sel);
                    metricNode.setTextColor(GREEN);
                    renderNodes();
                });
                toast("已切换到 " + sel);
            } else {
                toast("切换失败");
            }
        });
    }

    private void loadInstalledApps() {
        bg.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> infos = pm.getInstalledApplications(0);
            List<AppRow> list = new ArrayList<>();
            int selfUid = getApplicationInfo().uid;
            for (ApplicationInfo info : infos) {
                if (info.uid < 10000 || info.uid == selfUid) continue;
                String label = pm.getApplicationLabel(info).toString();
                list.add(new AppRow(info.uid, label, info.packageName));
            }
            Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                allApps = list;
                renderApps(appSearch == null ? "" : appSearch.getText().toString());
            });
        });
    }

    private void renderApps(String query) {
        if (appListContainer == null) return;
        String q = query.trim().toLowerCase(Locale.ROOT);
        appListContainer.removeAllViews();
        int shown = 0;
        for (AppRow app : allApps) {
            if (!q.isEmpty()
                    && !app.label.toLowerCase(Locale.ROOT).contains(q)
                    && !app.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            if (shown >= 80 && q.isEmpty()) break;
            shown++;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(roundRect(SURFACE, dp(12), dp(1), BORDER));

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.VERTICAL);
            TextView tv = new TextView(this);
            tv.setText(app.label);
            tv.setTextColor(TEXT);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setSingleLine(true);
            meta.addView(tv);

            TextView sub = new TextView(this);
            sub.setText(app.pkg + " · uid " + app.uid);
            sub.setTextColor(MUTED);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            sub.setSingleLine(true);
            meta.addView(sub);
            row.addView(meta, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            CheckBox cb = new CheckBox(this);
            String key = String.valueOf(app.uid);
            cb.setChecked(skipUids.contains(key));
            cb.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) skipUids.add(key);
                else skipUids.remove(key);
                prefs.edit().putStringSet(KEY_SKIP_UIDS, new HashSet<>(skipUids)).apply();
                appsHint.setText("已绕过 " + skipUids.size() + " 个应用（重启代理生效）");
            });
            row.addView(cb);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            appListContainer.addView(row, lp);
        }
        appsHint.setText("已绕过 " + skipUids.size() + " 个应用 · 显示 " + shown + "/" + allApps.size() + "（重启代理生效）");
    }

    private void runDetach() {
        bg.execute(() -> {
            try {
                installAssets();
                String out = execSu(BIN_PATH + " detach 2>&1 && " + BIN_PATH + " probe 2>&1 | grep -E 'hook '");
                runOnUiThread(() -> logView.setText(out));
                toast("已执行 Detach 恢复");
                refreshStatus(false);
            } catch (Exception e) {
                toast("Detach 失败: " + e.getMessage());
            }
        });
    }

    private void refreshStatus(boolean silent) {
        bg.execute(() -> {
            JSONObject st = sendUdsCommand("{\"cmd\":\"status\"}");
            boolean ok = st != null && st.optBoolean("ok", false);
            runOnUiThread(() -> {
                isRunning = ok;
                if (ok) {
                    powerHalo.setBackground(circle(GREEN_HALO, dp(1), GREEN_HALO_BORDER));
                    powerRing.setBackground(circle(GREEN_SOFT, dp(3), GREEN));
                    powerIcon.setColorFilter(GREEN, PorterDuff.Mode.SRC_IN);
                    powerTitle.setText("已连接");
                    powerSubtitle.setText("PID " + st.optInt("pid") + " · 点击断开");

                    String m = st.optString("mode", "");
                    if (!m.isEmpty() && !m.equals(currentMode)) {
                        currentMode = m;
                        updateModeButtons();
                    }

                    metricConns.setText(st.optInt("active_conns", 0) + " 条");
                    long tx = st.optLong("tx_bytes", 0);
                    long rx = st.optLong("rx_bytes", 0);
                    metricTraffic.setText("↑" + fmtBytes(tx) + " ↓" + fmtBytes(rx));
                    metricPort.setText(":" + st.optInt("tcp_port") + " · #" + st.optInt("epoch"));

                    String cur = st.optString("active_node", "");
                    if (!cur.isEmpty()) {
                        activeNode = cur;
                        metricNode.setText(cur);
                        metricNode.setTextColor(GREEN);
                    }
                    JSONArray arr = st.optJSONArray("nodes");
                    if (arr != null && arr.length() > 0 && lastNodes.isEmpty()) {
                        List<NodeRow> loaded = new ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) {
                            loaded.add(new NodeRow(arr.optString(i), "未测速", true, 9999));
                        }
                        lastNodes = loaded;
                        nodesHint.setText("已加载 " + loaded.size() + " 个运行中节点（点击切换）");
                        renderNodes();
                    }
                } else if (!silent || !powerTitle.getText().equals("点击启动")) {
                    activeNode = null;
                    powerHalo.setBackground(circle(HALO, dp(1), HALO_BORDER));
                    powerRing.setBackground(circle(SURFACE, dp(2), BORDER));
                    powerIcon.setColorFilter(MUTED, PorterDuff.Mode.SRC_IN);
                    powerTitle.setText("点击启动");
                    powerSubtitle.setText("Root 透明代理 · 无 VPN 钥匙图标");
                    metricConns.setText("—");
                    metricTraffic.setText("—");
                    metricPort.setText("—");
                }
            });
        });
    }

    private String fmtBytes(long b) {
        if (b < 1024) return b + "B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1fK", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1fM", b / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2fG", b / (1024.0 * 1024.0 * 1024.0));
    }

    private void refreshLogs() {
        bg.execute(() -> {
            String text;
            try {
                text = execSu("if [ -f " + LOG_PATH + " ]; then tail -n 60 " + LOG_PATH + "; else echo '暂无日志'; fi");
            } catch (Exception e) {
                text = "无法读取日志 (需要 Root): " + e.getMessage();
            }
            String finalText = text;
            runOnUiThread(() -> logView.setText(finalText));
        });
    }

    private void installAssets() throws IOException, InterruptedException {
        File c = getCacheDir();
        copyAsset("kite-next", new File(c, "kite-next"));
        copyAsset("kite-ebpf", new File(c, "kite-ebpf"));
        copyAsset("cn_direct.txt", new File(c, "cn_direct.txt"));
        copyAsset("proxy_domains.txt", new File(c, "proxy_domains.txt"));
        String cmd = "mkdir -p " + BASE_DIR + "/bin " + BASE_DIR + "/run " + BASE_DIR + "/rules && "
                + "cp " + new File(c, "kite-next").getAbsolutePath() + " " + BIN_PATH + " && "
                + "cp " + new File(c, "kite-ebpf").getAbsolutePath() + " " + BPF_PATH + " && "
                + "cp " + new File(c, "cn_direct.txt").getAbsolutePath() + " " + BASE_DIR + "/rules/cn_direct.txt && "
                + "cp " + new File(c, "proxy_domains.txt").getAbsolutePath() + " " + BASE_DIR + "/rules/proxy_domains.txt && "
                + "chmod 755 " + BIN_PATH + " && chmod 644 " + BPF_PATH + " "
                + BASE_DIR + "/rules/cn_direct.txt " + BASE_DIR + "/rules/proxy_domains.txt && "
                + "if [ ! -f " + CFG_PATH + " ]; then "
                + "printf '[listen]\\ntcp_port = 12346\\n[policy]\\ndirect_cn_defaults = true\\n"
                + "direct_domains_file = \"" + BASE_DIR + "/rules/cn_direct.txt\"\\n"
                + "proxy_domains_file = \"" + BASE_DIR + "/rules/proxy_domains.txt\"\\n"
                + "[control]\\nuds_path = \"" + SOCK_PATH + "\"\\nallowed_uids = [" + getApplicationInfo().uid + "]\\n' > "
                + CFG_PATH + " && chmod 600 " + CFG_PATH + "; "
                + "fi";
        execSu(cmd);
    }

    private void copyAsset(String name, File dest) throws IOException {
        try (InputStream in = getAssets().open(name);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private JSONObject sendUdsCommand(String jsonLine) {
        LocalSocket sock = new LocalSocket();
        try {
            sock.setSoTimeout(1200);
            sock.connect(new LocalSocketAddress(SOCK_PATH, LocalSocketAddress.Namespace.FILESYSTEM));
            OutputStream out = sock.getOutputStream();
            out.write((jsonLine + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = br.readLine();
            if (line != null) return new JSONObject(line);
        } catch (Exception ignored) {
            // SELinux may block untrusted_app from traversing /data/adb; fall back to su ctl.
        } finally {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
        }
        try {
            String safe = jsonLine.replace("'", "'\\''");
            String out = execSu(BIN_PATH + " ctl --sock " + SOCK_PATH + " '" + safe + "' 2>/dev/null");
            int start = out.indexOf('{');
            return start >= 0 ? new JSONObject(out.substring(start)) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private String execSu(String command) throws IOException, InterruptedException {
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

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private Button makeBtn(String text, int bg, int fg, boolean bordered) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundRect(bg, dp(12), bordered ? dp(1) : 0, BORDER));
        return b;
    }

    private GradientDrawable roundRect(int fill, int radius, int strokeW, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, strokeColor);
        return d;
    }

    private GradientDrawable circle(int fill, int strokeW, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(strokeW, strokeColor);
        return d;
    }

    private LinearLayout.LayoutParams weightLp(int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = left;
        lp.rightMargin = right;
        return lp;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
