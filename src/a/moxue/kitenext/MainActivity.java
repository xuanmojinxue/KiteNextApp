package a.moxue.kitenext;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String PREFS = "kitenext_prefs";
    private static final String KEY_SUB_URL = "sub_url";
    private static final String KEY_MODE = "routing_mode";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_AUTO_PROBE = "auto_probe";
    private static final String KEY_AUTO_SUB = "auto_sub";
    private static final String KEY_LAST_SYNC = "last_sub_sync_ms";
    private static final String KEY_SKIP_UIDS = "skip_uids";
    private static final long AUTO_SYNC_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final long AUTO_RULE_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private ThemePalette th;
    private SharedPreferences prefs;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable pollTask = new PollTask(this);

    private boolean isRunning = false;
    private boolean isForeground = false;
    private String currentMode = "rule";
    private String activeNode = null;
    private boolean isAutoNode = true;
    private Set<String> skipUids = new HashSet<>();

    // Live speed calculation state
    private long prevTx = -1;
    private long prevRx = -1;
    private long prevSampleMs = 0;

    // Navigation
    private View homePage;
    private View nodesPage;
    private View settingsPage;
    private TextView[] navItems = new TextView[3];
    private ImageView[] navIcons = new ImageView[3];
    private TextView topStatusPill;

    // Home widgets
    private FrameLayout powerHalo;
    private FrameLayout powerRing;
    private ImageView powerIcon;
    private TextView powerTitle;
    private TextView powerSubtitle;
    private TextView speedUpView;
    private TextView speedDownView;
    private TextView trafficTotalView;
    private TextView homeNodeName;
    private TextView homeNodeBadge;
    private TextView[] modeBtns = new TextView[3];
    private final String[] modeKeys = {"rule", "global", "direct"};
    private TextView homeConnsText;
    private TextView homeConnsSub;

    // Nodes widgets
    private TextView subSummaryTitle;
    private TextView subSummaryMeta;
    private LinearLayout autoSelectCard;
    private TextView autoSelectMeta;
    private TextView[] nodeFilterBtns = new TextView[3];
    private final String[] nodeFilterKeys = {"all", "reality", "hy2"};
    private String nodeFilter = "all";
    private TextView nodesHint;
    private LinearLayout nodeListContainer;
    private List<NodeRow> lastNodes = new ArrayList<>();

    // Settings widgets
    private TextView ruleStatusMeta;
    private TextView bypassCountMeta;
    private TextView[] themeBtns = new TextView[3];
    private final String[] themeKeys = {"system", "light", "dark"};

    private static final class PollTask implements Runnable {
        private final MainActivity owner;
        PollTask(MainActivity owner) { this.owner = owner; }
        @Override
        public void run() {
            if (!owner.isForeground) return;
            owner.refreshStatus(true);
            owner.ui.postDelayed(this, owner.isRunning ? 2000 : 4000);
        }
    }

    private static final class AppFilterWatcher implements TextWatcher {
        private final LinearLayout container;
        private final List<AppRow> allApps;
        private final MainActivity owner;
        AppFilterWatcher(MainActivity owner, LinearLayout container, List<AppRow> allApps) {
            this.owner = owner;
            this.container = container;
            this.allApps = allApps;
        }
        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
            owner.renderAppCheckList(container, allApps, s == null ? "" : s.toString());
        }
        @Override public void afterTextChanged(Editable s) {}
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        th = ThemePalette.resolve(this, prefs.getString(KEY_THEME, "system"));
        currentMode = prefs.getString(KEY_MODE, "rule");
        skipUids = new HashSet<>(prefs.getStringSet(KEY_SKIP_UIDS, new HashSet<>()));

        Window w = getWindow();
        w.setStatusBarColor(th.bg);
        w.setNavigationBarColor(th.surface);
        if (!th.isDark) {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        setContentView(buildRoot());
        updateModeButtons();
        updateThemeButtons();
        switchTab(0);
        loadInitialConfigNodes();
        refreshStatus(false);
        maybeAutoSyncSub();
        maybeAutoUpdateRules();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        ui.removeCallbacks(pollTask);
        ui.post(pollTask);
    }

    @Override
    protected void onPause() {
        isForeground = false;
        ui.removeCallbacks(pollTask);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(pollTask);
        bg.shutdownNow();
        super.onDestroy();
    }

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(th.bg);

        // Top Bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(16), dp(20), dp(10));

        TextView brand = new TextView(this);
        brand.setText("KiteNext");
        brand.setTextColor(th.text);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(brand, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        topStatusPill = new TextView(this);
        topStatusPill.setText("eBPF · 待机");
        topStatusPill.setTextColor(th.muted);
        topStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        topStatusPill.setTypeface(Typeface.DEFAULT_BOLD);
        topStatusPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        topStatusPill.setBackground(th.roundRect(th.surfaceAlt, dp(99), 0, 0));
        bar.addView(topStatusPill);
        root.addView(bar);

        // Page Host
        FrameLayout host = new FrameLayout(this);
        homePage = buildHomePage();
        nodesPage = buildNodesPage();
        settingsPage = buildSettingsPage();
        host.addView(homePage);
        host.addView(nodesPage);
        host.addView(settingsPage);
        root.addView(host, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 3-Tab Bottom Navigation
        View div = new View(this);
        div.setBackgroundColor(th.border);
        root.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(th.surface);
        nav.setPadding(0, dp(8), 0, dp(10));
        String[] labels = {"首页", "节点", "设置"};
        int[] icons = {R.drawable.ic_tab_home, R.drawable.ic_tab_nodes, R.drawable.ic_tab_settings};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(4), 0, dp(4));
            tab.setOnClickListener(v -> switchTab(idx));

            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            navIcons[i] = iv;
            tab.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tv.setPadding(0, dp(3), 0, 0);
            navItems[i] = tv;
            tab.addView(tv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            nav.addView(tab, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav);
        return root;
    }

    // ==================== TAB 1: HOME ====================

    private View buildHomePage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        p.setPadding(dp(20), dp(10), dp(20), dp(24));
        sv.addView(p);

        // Hero Power Button
        powerHalo = new FrameLayout(this);
        powerHalo.setBackground(th.circle(th.halo, dp(1), th.haloBorder));
        LinearLayout.LayoutParams haloLp = new LinearLayout.LayoutParams(dp(176), dp(176));
        haloLp.topMargin = dp(8);
        p.addView(powerHalo, haloLp);

        powerRing = new FrameLayout(this);
        powerRing.setBackground(th.circle(th.surface, dp(2), th.border));
        powerRing.setClickable(true);
        powerRing.setOnClickListener(v -> togglePower());

        powerIcon = new ImageView(this);
        powerIcon.setImageResource(R.drawable.ic_power);
        powerIcon.setColorFilter(th.muted, PorterDuff.Mode.SRC_IN);
        powerRing.addView(powerIcon, new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER));
        powerHalo.addView(powerRing, new FrameLayout.LayoutParams(dp(142), dp(142), Gravity.CENTER));

        powerTitle = new TextView(this);
        powerTitle.setText("点击启动");
        powerTitle.setTextColor(th.text);
        powerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        powerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        powerTitle.setPadding(0, dp(16), 0, dp(3));
        p.addView(powerTitle);

        powerSubtitle = new TextView(this);
        powerSubtitle.setText("Root 透明代理 · 无 VPN 钥匙图标");
        powerSubtitle.setTextColor(th.muted);
        powerSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        p.addView(powerSubtitle);

        // Live Speed & Traffic Strip
        LinearLayout speedCard = new LinearLayout(this);
        speedCard.setOrientation(LinearLayout.HORIZONTAL);
        speedCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        speedCard.setBackground(th.roundRect(th.surface, dp(14), dp(1), th.border));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(18);
        speedUpView = addSpeedCol(speedCard, "上传速率", "—");
        speedDownView = addSpeedCol(speedCard, "下载速率", "—");
        trafficTotalView = addSpeedCol(speedCard, "本次流量", "—");
        p.addView(speedCard, spLp);

        // Tappable Current Node Card
        LinearLayout nodeCard = new LinearLayout(this);
        nodeCard.setOrientation(LinearLayout.HORIZONTAL);
        nodeCard.setGravity(Gravity.CENTER_VERTICAL);
        nodeCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        nodeCard.setBackground(th.roundRect(th.surface, dp(14), dp(1), th.border));
        nodeCard.setOnClickListener(v -> showQuickNodePicker());
        LinearLayout.LayoutParams ncLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ncLp.topMargin = dp(12);

        LinearLayout ncLeft = new LinearLayout(this);
        ncLeft.setOrientation(LinearLayout.VERTICAL);
        TextView ncLbl = new TextView(this);
        ncLbl.setText("当前出站节点");
        ncLbl.setTextColor(th.muted);
        ncLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        ncLeft.addView(ncLbl);

        homeNodeName = new TextView(this);
        homeNodeName.setText("自动选择最快节点");
        homeNodeName.setTextColor(th.text);
        homeNodeName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        homeNodeName.setTypeface(Typeface.DEFAULT_BOLD);
        homeNodeName.setSingleLine(true);
        homeNodeName.setPadding(0, dp(3), 0, 0);
        ncLeft.addView(homeNodeName);
        nodeCard.addView(ncLeft, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        homeNodeBadge = new TextView(this);
        homeNodeBadge.setText("切换 ›");
        homeNodeBadge.setTextColor(th.blue);
        homeNodeBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        homeNodeBadge.setTypeface(Typeface.DEFAULT_BOLD);
        nodeCard.addView(homeNodeBadge);
        p.addView(nodeCard, ncLp);

        // Routing Mode Segmented Bar
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(th.roundRect(th.surfaceAlt, dp(12), dp(1), th.border));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = dp(12);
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

        // Tappable Active Connections Card
        LinearLayout connCard = new LinearLayout(this);
        connCard.setOrientation(LinearLayout.HORIZONTAL);
        connCard.setGravity(Gravity.CENTER_VERTICAL);
        connCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        connCard.setBackground(th.roundRect(th.surface, dp(14), dp(1), th.border));
        connCard.setOnClickListener(v -> showLiveConnectionsDialog());
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ccLp.topMargin = dp(12);

        LinearLayout ccLeft = new LinearLayout(this);
        ccLeft.setOrientation(LinearLayout.VERTICAL);
        homeConnsText = new TextView(this);
        homeConnsText.setText("实时连接 · 0 条");
        homeConnsText.setTextColor(th.text);
        homeConnsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        homeConnsText.setTypeface(Typeface.DEFAULT_BOLD);
        ccLeft.addView(homeConnsText);

        homeConnsSub = new TextView(this);
        homeConnsSub.setText("点击查看各应用实时分流详情");
        homeConnsSub.setTextColor(th.muted);
        homeConnsSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        homeConnsSub.setPadding(0, dp(2), 0, 0);
        ccLeft.addView(homeConnsSub);
        connCard.addView(ccLeft, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView ccArrow = new TextView(this);
        ccArrow.setText("查看 ›");
        ccArrow.setTextColor(th.blue);
        ccArrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ccArrow.setTypeface(Typeface.DEFAULT_BOLD);
        connCard.addView(ccArrow);
        p.addView(connCard, ccLp);

        return sv;
    }

    private TextView addSpeedCol(LinearLayout row, String label, String val) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(th.muted);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        col.addView(k);

        TextView v = new TextView(this);
        v.setText(val);
        v.setTextColor(th.text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0, dp(4), 0, 0);
        col.addView(v);

        row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    // ==================== TAB 2: NODES ====================

    private View buildNodesPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(p);

        // Compact Subscription Summary Card
        LinearLayout subCard = new LinearLayout(this);
        subCard.setOrientation(LinearLayout.VERTICAL);
        subCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        subCard.setBackground(th.roundRect(th.surface, dp(14), dp(1), th.border));

        LinearLayout subTop = new LinearLayout(this);
        subTop.setOrientation(LinearLayout.HORIZONTAL);
        subTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout subText = new LinearLayout(this);
        subText.setOrientation(LinearLayout.VERTICAL);
        subSummaryTitle = new TextView(this);
        subSummaryTitle.setTextColor(th.text);
        subSummaryTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        subSummaryTitle.setTypeface(Typeface.DEFAULT_BOLD);
        subText.addView(subSummaryTitle);

        subSummaryMeta = new TextView(this);
        subSummaryMeta.setTextColor(th.muted);
        subSummaryMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        subSummaryMeta.setPadding(0, dp(3), 0, 0);
        subText.addView(subSummaryMeta);
        subTop.addView(subText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button editBtn = th.makeBtn(this, "导入", th.surfaceAlt, th.text, true);
        editBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        editBtn.setOnClickListener(v -> showSubDialog());
        subTop.addView(editBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        subCard.addView(subTop);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(12), 0, 0);
        Button syncBtn = th.makeBtn(this, "更新订阅", th.blue, Color.WHITE, false);
        Button probeBtn = th.makeBtn(this, "一键测速", th.surfaceAlt, th.text, true);
        syncBtn.setOnClickListener(v -> {
            String saved = prefs.getString(KEY_SUB_URL, "").trim();
            if (!saved.isEmpty()) syncSubInput(saved, true);
            else showSubDialog();
        });
        probeBtn.setOnClickListener(v -> probeNodes());
        btns.addView(syncBtn, th.weightLp(0, dp(6)));
        btns.addView(probeBtn, th.weightLp(dp(6), 0));
        subCard.addView(btns);
        p.addView(subCard);
        refreshSubSummary();

        // Pinned Auto-Select Card
        autoSelectCard = new LinearLayout(this);
        autoSelectCard.setOrientation(LinearLayout.HORIZONTAL);
        autoSelectCard.setGravity(Gravity.CENTER_VERTICAL);
        autoSelectCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        autoSelectCard.setOnClickListener(v -> selectNode(null));
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        asLp.topMargin = dp(10);

        LinearLayout asInfo = new LinearLayout(this);
        asInfo.setOrientation(LinearLayout.VERTICAL);
        TextView asTitle = new TextView(this);
        asTitle.setText("自动选择最快节点");
        asTitle.setTextColor(th.text);
        asTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        asTitle.setTypeface(Typeface.DEFAULT_BOLD);
        asInfo.addView(asTitle);

        autoSelectMeta = new TextView(this);
        autoSelectMeta.setText("按测速延迟自动择优（切网后自动重测）");
        autoSelectMeta.setTextColor(th.muted);
        autoSelectMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        autoSelectMeta.setPadding(0, dp(2), 0, 0);
        asInfo.addView(autoSelectMeta);
        autoSelectCard.addView(asInfo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(autoSelectCard, asLp);
        refreshAutoCardStyle();

        // Protocol Filter Bar
        LinearLayout filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.HORIZONTAL);
        filterBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        filterBar.setBackground(th.roundRect(th.surfaceAlt, dp(10), dp(1), th.border));
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fbLp.topMargin = dp(10);
        String[] flabels = {"全部节点", "抗封 (Reality)", "极速 (Hy2)"};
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
        nodesHint.setText("节点列表");
        nodesHint.setTextColor(th.muted);
        nodesHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        nodesHint.setPadding(dp(4), dp(10), dp(4), dp(6));
        p.addView(nodesHint);

        nodeListContainer = new LinearLayout(this);
        nodeListContainer.setOrientation(LinearLayout.VERTICAL);
        p.addView(nodeListContainer);

        return sv;
    }

    // ==================== TAB 3: SETTINGS ====================

    private View buildSettingsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), dp(24));
        sv.addView(p);

        // Section 1: Rules & Bypass
        addSectionTitle(p, "分流与规则");
        LinearLayout ruleCard = makeCard();
        ruleStatusMeta = addActionRow(ruleCard, "分流规则库 (kite-rules-dat)",
                formatRuleMeta(), "立即更新", v -> updateRulesNow(true));
        addDivider(ruleCard);
        addSwitchRow(ruleCard, "自动更新规则库 (24h)", RuleUpdater.KEY_AUTO_RULES, true);
        addDivider(ruleCard);
        bypassCountMeta = addActionRow(ruleCard, "应用绕过白名单",
                "已绕过 " + skipUids.size() + " 个应用（银行 / 支付 / 游戏直连）",
                "管理 ›", v -> showBypassAppsDialog());
        p.addView(ruleCard);

        // Section 2: Automation
        addSectionTitle(p, "自动化");
        LinearLayout autoCard = makeCard();
        addSwitchRow(autoCard, "启动时自动测速选最快", KEY_AUTO_PROBE, true);
        addDivider(autoCard);
        addSwitchRow(autoCard, "打开 App 自动同步订阅 (6h)", KEY_AUTO_SUB, false);
        p.addView(autoCard);

        // Section 3: Appearance
        addSectionTitle(p, "外观主题");
        LinearLayout themeSeg = new LinearLayout(this);
        themeSeg.setOrientation(LinearLayout.HORIZONTAL);
        themeSeg.setPadding(dp(4), dp(4), dp(4), dp(4));
        themeSeg.setBackground(th.roundRect(th.surfaceAlt, dp(12), dp(1), th.border));
        String[] tLabels = {"跟随系统", "浅色", "深色"};
        for (int i = 0; i < 3; i++) {
            final String tk = themeKeys[i];
            TextView tv = new TextView(this);
            tv.setText(tLabels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tv.setPadding(0, dp(9), 0, dp(9));
            tv.setOnClickListener(v -> {
                prefs.edit().putString(KEY_THEME, tk).apply();
                recreate();
            });
            themeBtns[i] = tv;
            themeSeg.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        p.addView(themeSeg);

        // Section 4: Diagnostics & Recovery
        addSectionTitle(p, "诊断与安全恢复");
        LinearLayout diagCard = makeCard();
        addActionRow(diagCard, "查看实时运行日志", "显示守护进程最近 80 行日志", "查看 ›", v -> showLogsDialog());
        addDivider(diagCard);
        addActionRow(diagCard, "内核能力自检 (probe)", "检查 eBPF hook、TPROXY 与 netd 共存状态", "检测 ›", v -> showProbeDialog());
        addDivider(diagCard);
        addActionRow(diagCard, "紧急 Detach 恢复", "强杀或异常后一键摘除所有 eBPF hook", "执行", v -> runDetach());
        p.addView(diagCard);

        return sv;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(6), dp(14), dp(6));
        card.setBackground(th.roundRect(th.surface, dp(14), dp(1), th.border));
        return card;
    }

    private void addSectionTitle(LinearLayout parent, String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(th.muted);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(14), dp(4), dp(6));
        parent.addView(tv);
    }

    private void addDivider(LinearLayout parent) {
        View d = new View(this);
        d.setBackgroundColor(th.border);
        parent.addView(d, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private TextView addActionRow(LinearLayout parent, String title, String subtitle, String action, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        row.setOnClickListener(click);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(th.text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(t);

        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(th.muted);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setPadding(0, dp(2), 0, 0);
        left.addView(sub);
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView act = new TextView(this);
        act.setText(action);
        act.setTextColor(action.equals("执行") ? th.red : th.blue);
        act.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        act.setTypeface(Typeface.DEFAULT_BOLD);
        act.setPadding(dp(10), dp(4), 0, dp(4));
        row.addView(act);
        parent.addView(row);
        return sub;
    }

    private void addSwitchRow(LinearLayout parent, String title, String prefKey, boolean defVal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(th.text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(prefKey, defVal));
        sw.setOnCheckedChangeListener((b, checked) -> prefs.edit().putBoolean(prefKey, checked).apply());
        row.addView(sw);
        parent.addView(row);
    }

    // ==================== INTERACTIONS & DIALOGS ====================

    private void switchTab(int idx) {
        homePage.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        nodesPage.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            int color = i == idx ? th.blue : th.muted;
            navItems[i].setTextColor(color);
            navItems[i].setTypeface(i == idx ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            navIcons[i].setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
    }

    private void updateModeButtons() {
        for (int i = 0; i < 3; i++) {
            boolean active = modeKeys[i].equals(currentMode);
            modeBtns[i].setTextColor(active ? th.blue : th.muted);
            modeBtns[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            modeBtns[i].setBackground(active ? th.roundRect(th.surface, dp(9), dp(1), th.border) : null);
        }
    }

    private void updateThemeButtons() {
        String cur = prefs.getString(KEY_THEME, "system");
        for (int i = 0; i < 3; i++) {
            boolean active = themeKeys[i].equals(cur);
            themeBtns[i].setTextColor(active ? th.blue : th.muted);
            themeBtns[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            themeBtns[i].setBackground(active ? th.roundRect(th.surface, dp(9), dp(1), th.border) : null);
        }
    }

    private void updateNodeFilterButtons() {
        for (int i = 0; i < 3; i++) {
            boolean active = nodeFilterKeys[i].equals(nodeFilter);
            nodeFilterBtns[i].setTextColor(active ? th.blue : th.muted);
            nodeFilterBtns[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            nodeFilterBtns[i].setBackground(active ? th.roundRect(th.surface, dp(8), dp(1), th.border) : null);
        }
    }

    private void refreshAutoCardStyle() {
        if (autoSelectCard == null) return;
        autoSelectCard.setBackground(th.roundRect(
                isAutoNode ? th.blueSoft : th.surface,
                dp(12),
                dp(isAutoNode ? 2 : 1),
                isAutoNode ? th.blue : th.border));
    }

    private void setRoutingMode(String mode) {
        currentMode = mode;
        prefs.edit().putString(KEY_MODE, mode).apply();
        updateModeButtons();
        if (!isRunning) return;
        bg.execute(() -> {
            JSONObject resp = KiteCtl.sendCommand("{\"cmd\":\"set_mode\",\"mode\":\"" + mode + "\"}");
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
                    KiteCtl.stopDaemon();
                    toast("已停止并卸载 eBPF");
                } else {
                    KiteCtl.startDaemon(this, skipUids, currentMode);
                    toast("KiteNext 已启动");
                    if (prefs.getBoolean(KEY_AUTO_PROBE, true)) {
                        probeNodes();
                    }
                }
            } catch (Exception e) {
                toast("失败: " + e.getMessage());
            }
            prevTx = -1;
            prevRx = -1;
            runOnUiThread(() -> powerRing.setEnabled(true));
            refreshStatus(false);
        });
    }

    private void loadInitialConfigNodes() {
        bg.execute(() -> {
            List<String> names = KiteCtl.readNodeNamesFromConfig();
            if (names.isEmpty()) return;
            List<NodeRow> rows = new ArrayList<>();
            for (String n : names) {
                rows.add(new NodeRow(n, "未测速", true, 9999));
            }
            runOnUiThread(() -> {
                if (lastNodes.isEmpty()) {
                    lastNodes = rows;
                    refreshSubSummary();
                    nodesHint.setText("已加载 " + rows.size() + " 个本地节点（点击可切换）");
                    renderNodes();
                }
            });
        });
    }

    private void refreshStatus(boolean silent) {
        bg.execute(() -> {
            JSONObject st = KiteCtl.sendCommand("{\"cmd\":\"status\"}");
            boolean ok = st != null && st.optBoolean("ok", false);
            long nowMs = System.currentTimeMillis();
            runOnUiThread(() -> {
                isRunning = ok;
                if (ok) {
                    topStatusPill.setText("eBPF · 运行中");
                    topStatusPill.setTextColor(th.green);
                    topStatusPill.setBackground(th.roundRect(th.greenSoft, dp(99), 0, 0));

                    powerHalo.setBackground(th.circle(th.greenHalo, dp(1), th.greenHaloBorder));
                    powerRing.setBackground(th.circle(th.greenSoft, dp(3), th.green));
                    powerIcon.setColorFilter(th.green, PorterDuff.Mode.SRC_IN);
                    powerTitle.setText("已连接");

                    long startedAt = st.optLong("started_at", 0);
                    String uptime = startedAt > 0
                            ? ThemePalette.fmtDuration((nowMs / 1000) - startedAt)
                            : ("PID " + st.optInt("pid"));
                    powerSubtitle.setText("运行 " + uptime + " · 策略 #" + st.optInt("epoch") + " · 点击断开");

                    String m = st.optString("mode", "");
                    if (!m.isEmpty() && !m.equals(currentMode)) {
                        currentMode = m;
                        updateModeButtons();
                    }

                    long tx = st.optLong("tx_bytes", 0);
                    long rx = st.optLong("rx_bytes", 0);
                    if (prevTx >= 0 && prevSampleMs > 0 && nowMs > prevSampleMs) {
                        long dtMs = Math.max(500, nowMs - prevSampleMs);
                        long upBps = Math.max(0, (tx - prevTx) * 1000 / dtMs);
                        long dnBps = Math.max(0, (rx - prevRx) * 1000 / dtMs);
                        speedUpView.setText("↑ " + ThemePalette.fmtSpeed(upBps));
                        speedDownView.setText("↓ " + ThemePalette.fmtSpeed(dnBps));
                    } else {
                        speedUpView.setText("↑ 0 B/s");
                        speedDownView.setText("↓ 0 B/s");
                    }
                    prevTx = tx;
                    prevRx = rx;
                    prevSampleMs = nowMs;
                    trafficTotalView.setText(ThemePalette.fmtBytes(tx + rx));

                    int conns = st.optInt("active_conns", 0);
                    homeConnsText.setText("实时连接 · " + conns + " 条");
                    homeConnsSub.setText("点击查看各应用实时分流详情（:" + st.optInt("tcp_port") + "）");

                    String cur = st.optString("active_node", "");
                    if (!cur.isEmpty()) {
                        activeNode = cur;
                        homeNodeName.setText(cur);
                        boolean hy2 = cur.toLowerCase(Locale.ROOT).contains("hy2");
                        homeNodeBadge.setText((hy2 ? "HY2" : "REALITY") + " · 切换 ›");
                    }

                    JSONArray arr = st.optJSONArray("nodes");
                    if (arr != null && arr.length() > 0 && lastNodes.isEmpty()) {
                        List<NodeRow> loaded = new ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) {
                            loaded.add(new NodeRow(arr.optString(i), "未测速", true, 9999));
                        }
                        lastNodes = loaded;
                        refreshSubSummary();
                        nodesHint.setText("共 " + loaded.size() + " 个运行中节点（点击切换）");
                        renderNodes();
                    }
                } else if (!silent || !powerTitle.getText().equals("点击启动")) {
                    activeNode = null;
                    prevTx = -1;
                    prevRx = -1;
                    topStatusPill.setText("eBPF · 待机");
                    topStatusPill.setTextColor(th.muted);
                    topStatusPill.setBackground(th.roundRect(th.surfaceAlt, dp(99), 0, 0));

                    powerHalo.setBackground(th.circle(th.halo, dp(1), th.haloBorder));
                    powerRing.setBackground(th.circle(th.surface, dp(2), th.border));
                    powerIcon.setColorFilter(th.muted, PorterDuff.Mode.SRC_IN);
                    powerTitle.setText("点击启动");
                    powerSubtitle.setText("Root 透明代理 · 无 VPN 钥匙图标");
                    speedUpView.setText("—");
                    speedDownView.setText("—");
                    trafficTotalView.setText("—");
                    homeConnsText.setText("实时连接 · 未启动");
                    homeConnsSub.setText("启动后可查看各应用实时分流");
                    homeNodeName.setText(lastNodes.isEmpty() ? "尚未配置节点" : ("已就绪 " + lastNodes.size() + " 个节点"));
                    homeNodeBadge.setText("切换 ›");
                }
            });
        });
    }

    private void showQuickNodePicker() {
        if (lastNodes.isEmpty()) {
            switchTab(1);
            return;
        }
        String[] items = new String[lastNodes.size() + 1];
        items[0] = "⚡ 自动选择最快节点";
        for (int i = 0; i < lastNodes.size(); i++) {
            NodeRow r = lastNodes.get(i);
            String mark = (activeNode != null && activeNode.equals(r.name)) ? "● " : "";
            items[i + 1] = mark + r.name + (r.ok && !"未测速".equals(r.latency) ? ("  (" + r.latency + ")") : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("切换出站节点")
                .setItems(items, (d, which) -> {
                    if (which == 0) selectNode(null);
                    else selectNode(lastNodes.get(which - 1).name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showLiveConnectionsDialog() {
        if (!isRunning) {
            toast("请先启动 KiteNext");
            return;
        }
        bg.execute(() -> {
            JSONObject resp = KiteCtl.sendCommand("{\"cmd\":\"connections\"}");
            JSONArray arr = resp == null ? null : resp.optJSONArray("connections");
            StringBuilder sb = new StringBuilder();
            if (arr == null || arr.length() == 0) {
                sb.append("暂无最近连接记录");
            } else {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.optJSONObject(i);
                    if (c == null) continue;
                    String pkg = c.optString("pkg", "<unknown>");
                    String dom = c.optString("domain", "");
                    String dst = dom.isEmpty() ? c.optString("target", "") : dom;
                    String route = "proxy".equals(c.optString("route")) ? ("代理 · " + c.optString("node")) : "直连";
                    sb.append(pkg).append("\n  → ").append(dst).append("  [").append(route).append("]\n\n");
                }
            }
            String text = sb.toString().trim();
            runOnUiThread(() -> showMonoTextDialog("最近分流连接", text));
        });
    }

    private void showSubDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setHint("粘贴 https:// 订阅或 vless:// / hysteria2:// 链接");
        input.setHintTextColor(th.muted);
        input.setTextColor(th.text);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        input.setSingleLine(false);
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(th.roundRect(th.surfaceAlt, dp(10), dp(1), th.border));

        String existing = prefs.getString(KEY_SUB_URL, "").trim();
        String clip = readClipboardSub();
        if (!existing.isEmpty()) input.setText(existing);
        else if (clip != null) {
            input.setText(clip);
            toast("已自动识别剪贴板链接");
        }
        box.addView(input);

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(0, dp(10), 0, 0);
        Button pasteBtn = th.makeBtn(this, "从剪贴板粘贴", th.surfaceAlt, th.blue, true);
        Button clearBtn = th.makeBtn(this, "清空", th.surfaceAlt, th.muted, true);
        pasteBtn.setOnClickListener(v -> {
            String u = readClipboardSub();
            if (u != null) {
                input.setText(u);
                input.setSelection(u.length());
            } else {
                toast("剪贴板中没有有效订阅或节点链接");
            }
        });
        clearBtn.setOnClickListener(v -> input.setText(""));
        tools.addView(pasteBtn, th.weightLp(0, dp(6)));
        tools.addView(clearBtn, th.weightLp(dp(6), 0));
        box.addView(tools);

        new AlertDialog.Builder(this)
                .setTitle("导入订阅 / 节点")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并同步", (d, w) -> {
                    String u = input.getText().toString().trim();
                    if (u.isEmpty()) return;
                    syncSubInput(u, true);
                })
                .show();
    }

    private String readClipboardSub() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            if (text == null) return null;
            String s = text.toString().trim();
            if (s.startsWith("https://") || s.startsWith("vless://")
                    || s.startsWith("hysteria2://") || s.startsWith("hy2://")) {
                return s;
            }
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void syncSubInput(String input, boolean autoProbeAfter) {
        if (input.startsWith("https://")) {
            prefs.edit().putString(KEY_SUB_URL, input).apply();
        }
        runOnUiThread(() -> {
            refreshSubSummary();
            nodesHint.setText("正在通过系统网络拉取订阅...");
        });
        bg.execute(() -> {
            try {
                String out = SubFetcher.syncFromInput(this, input);
                prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply();
                List<String> names = KiteCtl.readNodeNamesFromConfig();
                List<NodeRow> fresh = new ArrayList<>();
                for (String n : names) fresh.add(new NodeRow(n, "未测速", true, 9999));
                runOnUiThread(() -> {
                    if (!fresh.isEmpty()) lastNodes = fresh;
                    nodesHint.setText(out);
                    refreshSubSummary();
                    renderNodes();
                });
                toast("同步完成（" + names.size() + " 个节点）");
                if (autoProbeAfter) probeNodes();
            } catch (Exception e) {
                runOnUiThread(() -> nodesHint.setText("同步失败: " + e.getMessage()));
                toast("同步失败: " + e.getMessage());
            }
        });
    }

    private void probeNodes() {
        runOnUiThread(() -> nodesHint.setText("正在并发测速..."));
        bg.execute(() -> {
            try {
                KiteCtl.installAssets(this);
                String out = KiteCtl.execSu(KiteCtl.BIN_PATH + " probe-nodes --config " + KiteCtl.CFG_PATH + " --timeout 6 2>&1");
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
                            try { ms = Integer.parseInt(lat.replace("ms", "")); } catch (Exception ignored) {}
                        }
                        rows.add(new NodeRow(name, lat, ok, ms));
                    }
                }
                runOnUiThread(() -> {
                    lastNodes = rows;
                    refreshSubSummary();
                    renderNodes();
                    nodesHint.setText("共探测 " + rows.size() + " 个节点（点击卡片切换）");
                });
            } catch (Exception e) {
                runOnUiThread(() -> nodesHint.setText("测速失败: " + e.getMessage()));
            }
        });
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
                payload.put("name", name == null ? JSONObject.NULL : name);
            } catch (Exception ignored) {
                return;
            }
            JSONObject resp = KiteCtl.sendCommand(payload.toString());
            if (resp != null && resp.optBoolean("ok", false)) {
                String sel = resp.optString("active_node", name == null ? "" : name);
                runOnUiThread(() -> {
                    isAutoNode = (name == null);
                    activeNode = sel;
                    homeNodeName.setText(sel.isEmpty() ? "自动选择最快节点" : sel);
                    refreshAutoCardStyle();
                    renderNodes();
                });
                toast(name == null ? ("已恢复自动选择（当前 " + sel + "）") : ("已切换到 " + sel));
            } else {
                toast("切换失败");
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
            boolean isBest = i == 0 && row.ok && !"未测速".equals(row.latency);
            boolean isActive = activeNode != null && activeNode.equals(row.name);
            card.setBackground(th.roundRect(
                    isActive ? th.greenSoft : th.surface,
                    dp(12),
                    dp(isActive ? 2 : 1),
                    isActive ? th.green : (isBest ? 0xFF86EFAC : th.border)));
            card.setOnClickListener(v -> selectNode(row.name));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText((isActive ? "● " : (isBest ? "★ " : "")) + row.name);
            name.setTextColor(th.text);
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
            protoPill.setTextColor(isHy2 ? th.yellow : th.blue);
            protoPill.setPadding(dp(6), dp(2), dp(6), dp(2));
            protoPill.setBackground(th.roundRect(isHy2 ? th.yellowSoft : th.blueSoft, dp(4), 0, 0));
            metaRow.addView(protoPill);

            TextView proto = new TextView(this);
            proto.setText(isActive ? (isAutoNode ? "  自动优选" : "  当前锁定") : "  点击切换");
            proto.setTextColor(isActive ? th.green : th.muted);
            proto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            metaRow.addView(proto);
            info.addView(metaRow);
            card.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(this);
            badge.setText(row.ok ? row.latency : "超时");
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(!row.ok ? th.red : ("未测速".equals(row.latency) ? th.muted : (row.ms < 800 ? th.green : th.yellow)));
            card.addView(badge);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            nodeListContainer.addView(card, lp);
        }
        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(lastNodes.isEmpty() ? "暂无节点，点击上方「导入」粘贴订阅或节点链接" : "该协议筛选下暂无节点");
            empty.setTextColor(th.muted);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(28), 0, dp(28));
            nodeListContainer.addView(empty);
        }
    }

    private void showBypassAppsDialog() {
        toast("正在读取应用列表...");
        bg.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> infos = pm.getInstalledApplications(0);
            List<AppRow> list = new ArrayList<>();
            int selfUid = getApplicationInfo().uid;
            for (ApplicationInfo info : infos) {
                if (info.uid < 10000 || info.uid == selfUid) continue;
                list.add(new AppRow(info.uid, pm.getApplicationLabel(info).toString(), info.packageName));
            }
            Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(16), dp(10), dp(16), dp(4));

                EditText search = new EditText(this);
                search.setHint("搜索应用名或包名");
                search.setHintTextColor(th.muted);
                search.setTextColor(th.text);
                search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                search.setSingleLine(true);
                search.setPadding(dp(10), dp(8), dp(10), dp(8));
                search.setBackground(th.roundRect(th.surfaceAlt, dp(10), dp(1), th.border));
                box.addView(search);

                ScrollView sv = new ScrollView(this);
                LinearLayout listBox = new LinearLayout(this);
                listBox.setOrientation(LinearLayout.VERTICAL);
                sv.addView(listBox);
                LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(360));
                svLp.topMargin = dp(8);
                box.addView(sv, svLp);

                search.addTextChangedListener(new AppFilterWatcher(this, listBox, list));
                renderAppCheckList(listBox, list, "");

                new AlertDialog.Builder(this)
                        .setTitle("应用绕过白名单（勾选直连）")
                        .setView(box)
                        .setPositiveButton("完成", (d, w) -> {
                            if (bypassCountMeta != null) {
                                bypassCountMeta.setText("已绕过 " + skipUids.size() + " 个应用（重启代理生效）");
                            }
                        })
                        .show();
            });
        });
    }

    void renderAppCheckList(LinearLayout container, List<AppRow> allApps, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        container.removeAllViews();
        int shown = 0;
        for (AppRow app : allApps) {
            if (!q.isEmpty()
                    && !app.label.toLowerCase(Locale.ROOT).contains(q)
                    && !app.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            if (shown >= 60 && q.isEmpty()) break;
            shown++;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(8), dp(6), dp(8));

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.VERTICAL);
            TextView tv = new TextView(this);
            tv.setText(app.label);
            tv.setTextColor(th.text);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setSingleLine(true);
            meta.addView(tv);

            TextView sub = new TextView(this);
            sub.setText(app.pkg + " · uid " + app.uid);
            sub.setTextColor(th.muted);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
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
            });
            row.addView(cb);
            container.addView(row);
        }
    }

    private void showLogsDialog() {
        bg.execute(() -> {
            String text;
            try {
                text = KiteCtl.execSu("if [ -f " + KiteCtl.LOG_PATH + " ]; then tail -n 80 " + KiteCtl.LOG_PATH + "; else echo '暂无日志'; fi");
            } catch (Exception e) {
                text = "读取日志失败: " + e.getMessage();
            }
            String finalText = text;
            runOnUiThread(() -> showMonoTextDialog("守护进程日志", finalText));
        });
    }

    private void showProbeDialog() {
        bg.execute(() -> {
            String text;
            try {
                KiteCtl.installAssets(this);
                text = KiteCtl.execSu(KiteCtl.BIN_PATH + " probe 2>&1");
            } catch (Exception e) {
                text = "自检失败: " + e.getMessage();
            }
            String finalText = text;
            runOnUiThread(() -> showMonoTextDialog("内核能力自检", finalText));
        });
    }

    private void showMonoTextDialog(String title, String content) {
        ScrollView sv = new ScrollView(this);
        sv.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextColor(th.text);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void runDetach() {
        bg.execute(() -> {
            try {
                KiteCtl.installAssets(this);
                String out = KiteCtl.execSu(KiteCtl.BIN_PATH + " detach 2>&1 && " + KiteCtl.BIN_PATH + " probe 2>&1 | grep -E 'hook '");
                runOnUiThread(() -> showMonoTextDialog("Detach 恢复结果", out));
                refreshStatus(false);
            } catch (Exception e) {
                toast("Detach 失败: " + e.getMessage());
            }
        });
    }

    private void maybeAutoSyncSub() {
        if (!prefs.getBoolean(KEY_AUTO_SUB, false)) return;
        String url = prefs.getString(KEY_SUB_URL, "").trim();
        if (!url.startsWith("https://")) return;
        long last = prefs.getLong(KEY_LAST_SYNC, 0L);
        if (System.currentTimeMillis() - last < AUTO_SYNC_INTERVAL_MS) return;
        syncSubInput(url, false);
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
                runOnUiThread(() -> {
                    if (ruleStatusMeta != null) ruleStatusMeta.setText(formatRuleMeta());
                });
                if (force || res.updated) toast(res.message);
            } catch (Exception e) {
                if (force) toast("规则更新失败: " + e.getMessage());
            }
        });
    }

    private String formatRuleMeta() {
        long last = prefs.getLong(RuleUpdater.KEY_RULE_UPDATED, 0L);
        return last == 0L
                ? "内置 110k 国内域名 + 12k 国内 IP段"
                : ("已同步 · 更新于 " + formatRelativeTime(last));
    }

    private void refreshSubSummary() {
        if (subSummaryTitle == null || subSummaryMeta == null) return;
        String url = prefs.getString(KEY_SUB_URL, "").trim();
        if (url.isEmpty()) {
            subSummaryTitle.setText(lastNodes.isEmpty() ? "尚未添加订阅" : ("本地已导入 " + lastNodes.size() + " 个节点"));
            subSummaryMeta.setText("点击右侧「导入」支持订阅链接或单条分享链接");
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

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private int dp(int v) {
        return th.dp(this, v);
    }
}
