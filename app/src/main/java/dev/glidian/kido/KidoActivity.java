package dev.glidian.kido;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * KIDŌ home screen. The screen is a big board with three sections (main panels, a honeycomb of the
 * other apps, inputs and settings). Moving between sections pans the board and the new section draws
 * itself in. A fixed HUD on top holds the clock, section tabs and a status block that takes the
 * color of whatever is focused.
 */
public class KidoActivity extends Activity {
    private static final int[][] ZONES = {{0, 0}, {1900, 220}, {720, 1180}};
    // Each section has a big kanji beside its title and a short one on its tab; the words are in strings.xml.
    private static final String[] ZONE_KANJI = {"主要", "アプリ", "制御系統"};
    private static final String[] TAB_KANJI = {"主要", "アプリ", "制御"};
    private static final int[] ZONE_TITLES = {R.string.zone_main, R.string.zone_apps, R.string.zone_system};
    private static final int[] ZONE_TABS = {R.string.zone_main_tab, R.string.zone_apps_tab, R.string.zone_system_tab};
    // The section tabs under the clock: left edge, step from one tab to the next, and tab width. The data block and
    // the NOW PLAYING panel above them span exactly the same width.
    private static final int TAB_X = 730, TAB_STEP = 146, TAB_W = 136;
    private static final int NP_W = TAB_STEP * 2 + TAB_W;
    private static final long IDLE_MS = 45_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PathInterpolator snap = new PathInterpolator(0.77f, 0f, 0.18f, 1f);
    // Starts fast and settles softly: the motion answers the remote at once, so the TV feels quick.
    private final PathInterpolator fluid = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private FrameLayout root, board, launch, menu;
    private View glow;
    private FrameLayout plate;
    private TextView plateKanji, plateEn, subLeft, subRight, footerZone, toast;
    private GradientDrawable plateBg, subBg, glowBg;
    private final TextView[] tabText = new TextView[6];
    private final GlowView[] tabBar = new GlowView[3];
    private final GlowView[] zoneGlow = new GlowView[3];
    private GlowView plateHalo;
    private final GradientDrawable[] tabBg = new GradientDrawable[3];
    private TextView dateText;
    private View menuOrigin;
    private TextView menuNote;
    private boolean appsChanged;
    private boolean holding;
    private long lastMoveAt, landedAt;
    private View pendingStatus;
    private static final long HOLD_STEP_MS = 125, EDGE_PAUSE_MS = 550, SETTLE_MS = 180;
    private TextView readLink, readUpdated;
    private float wifiLevel = 1f;
    private String wifiRate = "";
    private final TraceView[] zoneFrames = new TraceView[3];
    private final View[] zoneAccents = new View[3];
    private final TextView[] zoneTags = new TextView[3];
    private final String[] zoneTagFormat = new String[3];
    private final int[] zoneTagCount = new int[3];

    private TextView readCh, readName;
    private PillsView readPills, detailPills;
    private TextView detailHead, detailRate;
    private final List<TextView> linkRows = new ArrayList<>();
    private LinearLayout linkList;
    private android.widget.ScrollView linkBox;
    private int linkTop;

    private final List<View> favViews = new ArrayList<>();
    private final List<HexView> hexViews = new ArrayList<>();
    // The honeycomb shows two rows at a time and slides up as focus goes down, so no hex is cut off.
    private static final int HEX_PITCH = 214;
    private int hiveTop;
    private boolean hiveMoved;      // the last focus change slid the honeycomb, so the glow travels with it
    private TextView hiveMore;
    private final List<View> sysViews = new ArrayList<>();
    private final List<App> netApps = new ArrayList<>();

    private FrameLayout alert, boot;
    private View scan;
    private TextView alertDetail, ticker, dataLabels, dataValues;
    /** What the footer says about the focused tile. Kept out of the log ring, which the SYS-CHK tick drains. */
    private String focusLabel = "";
    // NOW PLAYING: an opt-in panel that takes the data block's place while something plays.
    private NowPlaying nowPlaying;
    private FrameLayout npPanel;
    private View npAccent;
    private GradientDrawable npBg, npTagBg;
    private TextView npTag, npHead, npTitle, npArtist, npState;
    private String npArtistLine = "";
    private int npColor;
    private View npReturn;      // where focus goes back to when it leaves the panel
    private SegClockView npTime;
    private PlayGlyph npGlyph;
    private PillsView npMeter;
    private String npLast;
    private final Map<String, App> appsByPkg = new HashMap<>();
    private final Map<String, TextView> inputMeta = new HashMap<>();
    private final Map<String, String> inputLabels = new HashMap<>();
    // HDMI ports by input id: the port's own label ("HDMI 1"), its number, and the views that show the device on it.
    private final Map<String, String> inputPortLabel = new HashMap<>();
    private final Map<String, Integer> inputPortNo = new HashMap<>();
    private final Map<String, TextView> inputNameViews = new HashMap<>();
    private final Map<String, TextView> inputPortViews = new HashMap<>();
    private final Map<String, String[]> inputStatus = new HashMap<>();
    private int inputNameWidth;     // room for a device name left of the big port number
    private final Map<String, String> cecSeen = new HashMap<>();   // port id -> CEC device last seen on it
    private TvInputManager tvInputs;
    private String alertInput;
    private Beeps beeps;
    private SharedPreferences prefs;
    private long lastKeyAt, lastLogAt;
    private int inputCount, channelCount, sysCheck = 41;
    private boolean resumed;
    private ValueAnimator alertPulse;
    private final List<String> logLines = new ArrayList<>();

    private int zone = 0;
    private int plateColor = Kido.RED;
    private View lastFocused;
    private boolean idle;

    static final class App {
        final String pkg;
        final Kido.Look look;
        final Intent launch;
        String ch;

        App(String pkg, Kido.Look look, Intent launch) {
            this.pkg = pkg;
            this.look = look;
            this.launch = launch;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Kido.scale = getResources().getDisplayMetrics().widthPixels / 1920f;
        Kido.loadFonts(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(Kido.VOID);
        setContentView(root);
        prefs = getSharedPreferences("kido", MODE_PRIVATE);
        Kido.applyTheme(prefs.getInt("theme", 0));
        beeps = new Beeps(prefs.getBoolean("sound", true));
        nowPlaying = new NowPlaying(this, handler, this::showNowPlaying);
        build();
        tvInputs = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tvInputs != null) tvInputs.registerCallback(inputWatch, handler);
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(packageWatch, pf);
        maybeBoot();
    }

    @Override
    protected void onDestroy() {
        if (tvInputs != null) tvInputs.unregisterCallback(inputWatch);
        unregisterReceiver(packageWatch);
        beeps.release();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- building

    private void build() {
        root.removeAllViews();
        favViews.clear();
        hexViews.clear();
        hints.clear();
        sysViews.clear();
        netApps.clear();
        linkRows.clear();
        inputMeta.clear();
        inputLabels.clear();
        inputPortLabel.clear();
        inputPortNo.clear();
        inputNameViews.clear();
        inputPortViews.clear();
        inputStatus.clear();
        zone = 0;
        menu = null;
        menuNote = null;

        board = new FrameLayout(this);
        board.setBackground(Backdrop.hexGrid(getResources(), Kido.withAlpha(Kido.AMBER, 0.07f)));
        root.addView(board, new FrameLayout.LayoutParams(Kido.px(3900), Kido.px(2300)));
        List<App> apps = loadApps();
        channelCount = apps.size();
        appsByPkg.clear();
        for (App a : apps) appsByPkg.put(a.pkg, a);
        List<App> favs = new ArrayList<>(), rest = new ArrayList<>();
        for (String pkg : pins(apps)) {
            for (App a : apps) if (a.pkg.equals(pkg)) favs.add(a);
        }
        for (App a : apps) if (!favs.contains(a)) rest.add(a);
        // The honeycomb keeps the order set with MOVER; apps it has never seen go last, alphabetically.
        List<String> order = savedOrder();
        Collections.sort(rest, (a, b) -> {
            int ia = order.indexOf(a.pkg), ib = order.indexOf(b.pkg);
            if (ia < 0 && ib < 0) return 0;
            if (ia < 0) return 1;
            if (ib < 0) return -1;
            return ia - ib;
        });
        int n = 1;
        for (App a : favs) a.ch = String.format(Locale.ROOT, "%02d", n++);
        for (App a : rest) a.ch = String.format(Locale.ROOT, "%02d", n++);

        buildMain(zone(0), favs);
        buildNetwork(zone(1), rest);
        buildSystem(zone(2));
        linkEdges();

        buildHud();
        launch = new FrameLayout(this);
        launch.setBackgroundColor(0xFF050403);
        launch.setVisibility(View.GONE);
        root.addView(launch, match());
        buildAlert();
        scan = new View(this);
        scan.setBackground(Backdrop.scanlines(getResources(), 0x30000000));
        root.addView(scan, match());

        if (!favViews.isEmpty()) favViews.get(0).requestFocus();
        root.post(() -> intro(zone));
    }

    private List<App> loadApps() {
        PackageManager pm = getPackageManager();
        Intent probe = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<App> out = new ArrayList<>();
        List<String> hidden = Arrays.asList(Kido.HIDDEN);
        for (ResolveInfo ri : pm.queryIntentActivities(probe, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || hidden.contains(pkg)) continue;
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) continue;
            String label = String.valueOf(ri.loadLabel(pm));
            out.add(new App(pkg, Kido.lookFor(this, pm, ri, pkg, label), i));
        }
        Collections.sort(out, (a, b) -> a.look.name.compareToIgnoreCase(b.look.name));
        return out;
    }

    private FrameLayout zone(int index) {
        FrameLayout z = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Kido.px(1920), Kido.px(1080));
        lp.leftMargin = Kido.px(ZONES[index][0]);
        lp.topMargin = Kido.px(ZONES[index][1]);
        board.addView(z, lp);

        // Console bezel: a thin frame with a green-to-orange accent along the top.
        TraceView frame = new TraceView(this);
        // The frame starts below the section title (kanji and name), so the title never sits on its top line.
        place(z, frame, 30, 432, 1840, 608);
        zoneFrames[index] = frame;
        View accent = new View(this);
        accent.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Kido.withAlpha(Kido.LIME, 0.55f), Kido.withAlpha(Kido.AMBER, 0.5f), Kido.withAlpha(Kido.RED, 0.55f)}));
        accent.setPivotX(0);
        place(z, accent, 30, 344, 1500, 8);
        zoneAccents[index] = accent;
        GlowView g = new GlowView(this, Kido.px(44), index == 1);
        g.setAlpha(0f);
        place(z, g, 0, 0, 10, 10);
        zoneGlow[index] = g;
        place(z, new RulerView(this, ZONES[index][1] + 440), 36, 446, 64, 580);

        LinearLayout title = row();
        title.addView(text(ZONE_KANJI[index], Kido.mincho, 46, Kido.AMBER, 0));
        title.addView(gap(18));
        title.addView(text(str(ZONE_TITLES[index]), Kido.condBold, 30, Kido.INK, 0.14f));
        title.addView(gap(14));
        title.addView(text("SEC-0" + (index + 1), Kido.mono, 22, Kido.DIM, 0));
        place(z, title, 120, 360, -1, -1);
        return z;
    }

    private void buildMain(FrameLayout z, List<App> favs) {
        TextView tag = counter(0, str(R.string.favorites_count), favs.size());
        tag.setGravity(Gravity.END);
        place(z, tag, 1100, 376, 700, -1);

        for (int i = 0; i < favs.size(); i++) {
            View card = card(favs.get(i));
            place(z, card, 122 + i * 340, 452, 316, 372);
            favViews.add(card);
        }

        LinearLayout read = row();
        read.setBackground(box(Kido.PANEL, Kido.LINE, 2));
        read.setPadding(Kido.px(28), 0, Kido.px(28), 0);
        read.setGravity(Gravity.CENTER_VERTICAL);
        read.addView(text("CH ", Kido.mono, 25, Kido.DIM, 0));
        readCh = text("01", Kido.mono, 25, Kido.INK, 0);
        read.addView(readCh);
        read.addView(gap(46));
        read.addView(text("WI-FI ", Kido.mono, 25, Kido.DIM, 0));
        readPills = new PillsView(this, 20);
        read.addView(readPills, new LinearLayout.LayoutParams(Kido.px(300), Kido.px(26)));
        read.addView(gap(46));
        read.addView(text(str(R.string.read_updated) + " ", Kido.mono, 25, Kido.DIM, 0));
        readUpdated = text("", Kido.mono, 25, Kido.INK, 0);
        read.addView(readUpdated);
        read.addView(gap(46));
        read.addView(text(str(R.string.read_link) + " ", Kido.mono, 25, Kido.DIM, 0));
        readLink = text("", Kido.mono, 25, Kido.GREEN, 0);
        read.addView(readLink);
        read.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        read.addView(text("OK ", Kido.mono, 25, Kido.DIM, 0));
        readName = text("", Kido.mono, 25, Kido.INK, 0);
        read.addView(readName);
        place(z, read, 122, 880, 1676, 74);

        place(z, text("▼ 制御 " + str(R.string.zone_system_tab), Kido.condBold, 26, Kido.DIM, 0.14f), 122, 966, -1, -1);
        place(z, hint(), 560, 970, 800, -1);
        TextView right = text("アプリ " + str(R.string.zone_apps_tab) + " ▶", Kido.condBold, 26, Kido.DIM, 0.14f);
        right.setGravity(Gravity.END);
        place(z, right, 1300, 966, 500, -1);
    }

    private View card(App app) {
        FrameLayout c = new FrameLayout(this);
        c.setFocusable(true);
        c.setClickable(true);
        GradientDrawable bg = box(Kido.PANEL, Kido.LINE, 2);
        c.setBackground(bg);
        TextView code = text("CH." + app.ch, Kido.mono, 26, Kido.DIM, 0);
        place(c, code, 24, 20, -1, -1);
        LinearLayout cat = row();
        cat.setGravity(Gravity.BOTTOM);
        TextView kanji = text(app.look.kanji, Kido.mincho, 30, Kido.INK, 0);
        TextView en = text(app.look.category, Kido.condBold, 20, Kido.INK, 0.14f);
        cat.addView(kanji);
        cat.addView(gap(8));
        cat.addView(en);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP);
        lp.topMargin = Kido.px(18);
        lp.rightMargin = Kido.px(24);
        c.addView(cat, lp);
        // Long category names (REPRODUCTOR, HERRAMIENTAS) shrink a little so they never run into the channel code.
        float room = Kido.px(316 - 24 - 24 - 12 - 8) - code.getPaint().measureText(code.getText().toString())
                - kanji.getPaint().measureText(app.look.kanji);
        fitLine(en, (int) room);
        TextView name = text(app.look.name.toUpperCase(Locale.ROOT), Kido.mincho, 50, Kido.CREAM, 0);
        final ImageView emblem = app.look.emblem != 0 ? new ImageView(this) : null;
        if (emblem != null) {
            // A themed emblem fills the middle of the card in the theme's color, with the name on one line under it.
            emblem.setImageResource(app.look.emblem);
            emblem.setScaleType(ImageView.ScaleType.FIT_CENTER);
            emblem.setImageTintList(ColorStateList.valueOf(Kido.AMBER));
            place(c, emblem, 24, 66, 268, 136);
            name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Kido.px(40));
            name.setSingleLine(true);
            fitLine(name, Kido.px(268));
            place(c, name, 24, 214, 268, -1);
        } else {
            fitWords(name, Kido.px(268));
            name.setGravity(Gravity.BOTTOM);
            name.setMaxLines(2);
            name.setLineSpacing(0, 0.92f);
            place(c, name, 24, 110, 268, 180);
        }
        GlowView stripe = new GlowView(this, Kido.px(14), false);
        stripe.setColor(app.look.glow);
        place(c, stripe, 10, 286, 296, 38);
        TextView ready = text(str(R.string.ready), Kido.mono, 22, Kido.DIM, 0);
        place(c, ready, 24, 326, -1, -1);
        TextView ads = text(str(R.string.ads), Kido.mono, 22, Kido.DIM, 0);
        ads.setGravity(Gravity.END);
        place(c, ads, 160, 326, 132, -1);

        c.setTag(new Item(0, app, -1));
        c.setOnClickListener(v -> launch(app));
        c.setOnLongClickListener(v -> {
            openMenu(v, app, true);
            return true;
        });
        c.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? Kido.ORANGE : Kido.PANEL);
            bg.setStroke(Kido.px(has ? 3 : 2), has ? Kido.FOCUS_RIM : Kido.LINE);
            int t = has ? Kido.DARK_TEXT : 0;
            code.setTextColor(has ? 0xFF1A0D00 : Kido.DIM);
            kanji.setTextColor(has ? t : Kido.INK);
            en.setTextColor(has ? t : Kido.INK);
            name.setTextColor(has ? t : Kido.CREAM);
            if (emblem != null) emblem.setImageTintList(ColorStateList.valueOf(has ? t : Kido.AMBER));
            stripe.setColor(has ? 0xFF120800 : app.look.glow);
            stripe.setGlowing(!has);
            ready.setTextColor(has ? 0xFF1A0D00 : Kido.DIM);
            ads.setTextColor(has ? 0xFF1A0D00 : Kido.DIM);
            v.animate().translationY(has ? -Kido.px(12) : 0).setDuration(300).setInterpolator(snap).start();
            if (has) focused(v);
        });
        return c;
    }

    private void buildNetwork(FrameLayout z, List<App> rest) {
        TextView tag = counter(1, str(R.string.channels_count), rest.size());
        tag.setGravity(Gravity.END);
        place(z, tag, 1100, 376, 700, -1);

        int i = 0, rowIndex = 0;
        while (i < rest.size()) {
            int perRow = rowIndex % 2 == 0 ? 5 : 4;
            for (int c = 0; c < perRow && i < rest.size(); c++, i++) {
                App app = rest.get(i);
                HexView hex = new HexView(this, app.look, "CH." + app.ch);
                hex.setTag(new Item(1, app, rowIndex));
                hex.setOnClickListener(v -> launch(app));
                hex.setOnLongClickListener(v -> {
                    openMenu(v, app, false);
                    return true;
                });
                hex.setOnFocusChangeListener((v, has) -> { if (has) focused(v); });
                float x = 150 + c * 246 + (rowIndex % 2 == 1 ? 123 : 0);
                float y = 452 + rowIndex * 214;
                place(z, hex, x, y, 232, 266);
                hexViews.add(hex);
                netApps.add(app);
            }
            rowIndex++;
        }

        hiveMore = text("", Kido.condBold, 26, Kido.DIM, 0.14f);
        hiveMore.setGravity(Gravity.END);
        place(z, hiveMore, 900, 966, 500, -1);
        scrollHive(0, false);

        // Link status panel: every channel in the honeycomb, plus a detail block for the focused one.
        FrameLayout panel = new FrameLayout(this);
        panel.setBackground(box(Kido.PANEL, Kido.LINE, 2));
        LinearLayout head = row();
        head.setGravity(Gravity.BOTTOM);
        head.addView(text("回線", Kido.mincho, 28, Kido.AMBER, 0));
        head.addView(gap(10));
        head.addView(text(str(R.string.link_status), Kido.condBold, 26, Kido.AMBER, 0.14f));
        place(panel, head, 26, 22, -1, -1);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (App app : netApps) {
            TextView r = text("  CH." + app.ch + " " + app.look.name.toUpperCase(Locale.ROOT), Kido.mono, 22, Kido.DIM, 0);
            r.setSingleLine(true);
            r.setEllipsize(TextUtils.TruncateAt.END);
            r.setTag(app);
            list.addView(r);
            linkRows.add(r);
        }
        // The list scrolls inside a fixed window so the focused channel is never the clipped last line.
        // A ScrollView only to measure the list at full height and clip it; it never takes focus or scrolls itself.
        linkBox = new android.widget.ScrollView(this);
        linkBox.setFocusable(false);
        linkBox.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        linkBox.setVerticalScrollBarEnabled(false);
        linkBox.setOverScrollMode(View.OVER_SCROLL_NEVER);
        linkBox.addView(list, new FrameLayout.LayoutParams(-1, -2));
        linkList = list;
        linkTop = 0;
        place(panel, linkBox, 26, 70, 318, 290);
        View sep = new View(this);
        sep.setBackgroundColor(Kido.LINE);
        place(panel, sep, 0, 370, 370, 2);
        TextView rx = text("受信", Kido.mincho, 44, Kido.AMBER, 0);
        place(panel, rx, 22, 398, -1, -1);
        detailHead = text("", Kido.mono, 19, Kido.DIM, 0);
        place(panel, detailHead, 130, 392, 220, -1);
        detailPills = new PillsView(this, 20);
        place(panel, detailPills, 130, 424, 210, 18);
        detailRate = text("", Kido.mono, 19, Kido.DIM, 0);
        place(panel, detailRate, 130, 452, 220, -1);
        place(z, panel, 1430, 452, 370, 500);

        place(z, text("◀ 主要 " + str(R.string.zone_main_tab), Kido.condBold, 26, Kido.DIM, 0.14f), 122, 966, -1, -1);
        // Centered under the honeycomb rather than the screen, so it stays clear of the "more channels" note.
        place(z, hint(), 365, 970, 800, -1);
    }

    private void buildSystem(FrameLayout z) {
        List<String[]> entries = new ArrayList<>();      // {label, number, meta-left, meta-right, inputId}
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim != null) {
            List<TvInputInfo> inputs = new ArrayList<>();
            List<String> hdmiIds = new ArrayList<>();
            for (TvInputInfo info : tim.getTvInputList()) {
                if (info.isPassthroughInput() && info.getType() == TvInputInfo.TYPE_HDMI) hdmiIds.add(info.getId());
            }
            // An HDMI-CEC device (a console, a player) is its own input whose parent is the HDMI port it is
            // plugged into. Only the ports become boxes; the devices name them.
            for (TvInputInfo info : tim.getTvInputList()) {
                if (!info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_HDMI) continue;
                String parent = info.getParentId();
                if (parent == null || !hdmiIds.contains(parent)) inputs.add(info);
            }
            Collections.sort(inputs, (a, b) -> String.valueOf(a.loadLabel(this)).compareToIgnoreCase(String.valueOf(b.loadLabel(this))));
            int port = 1;
            for (TvInputInfo info : inputs) {
                String label = String.valueOf(info.loadLabel(this)).toUpperCase(Locale.ROOT);
                if (!label.contains("HDMI")) label = "HDMI " + label;
                boolean linked = tim.getInputState(info.getId()) == TvInputManager.INPUT_STATE_CONNECTED
                        || cecDeviceOn(tim, info.getId()) != null;
                String num = label.replaceAll("[^0-9]", "");
                inputPortLabel.put(info.getId(), label);
                inputPortNo.put(info.getId(), port);
                cecSeen.put(info.getId(), cecDeviceOn(tim, info.getId()));
                String dev = deviceOn(tim, info.getId());
                entries.add(new String[]{dev != null ? dev : label, num.isEmpty() ? String.valueOf(port) : num,
                        dev != null ? label : str(R.string.port_n, port), str(linked ? R.string.linked : R.string.empty),
                        info.getId()});
                port++;
            }
        }
        inputCount = entries.size();
        entries.add(new String[]{"WI-FI", "", str(R.string.wifi_home), str(R.string.wifi_network), null});
        entries.add(new String[]{str(R.string.settings), "", str(R.string.settings_system), str(R.string.settings_config), null});

        TextView tag = counter(2, str(R.string.inputs_count), inputCount);
        tag.setGravity(Gravity.END);
        place(z, tag, 1100, 376, 700, -1);

        int n = entries.size();
        float w = Math.min(316, (1676 - 24f * (n - 1)) / n);
        for (int i = 0; i < n; i++) {
            String[] e = entries.get(i);
            boolean isInput = i < inputCount;
            String jp = isInput ? "入力" : i == inputCount ? "無線" : "設定";
            String kanji = isInput ? "入力" : i == inputCount ? "通信" : "設定";
            String en = str(isInput ? R.string.input : i == inputCount ? R.string.wireless : R.string.settings);
            FrameLayout box = new FrameLayout(this);
            box.setFocusable(true);
            box.setClickable(true);
            GradientDrawable bg = box(Kido.PANEL, Kido.LINE, 2);
            box.setBackground(bg);
            TextView k = text(jp, Kido.mincho, 54, Kido.AMBER, 0);
            place(box, k, 24, 18, -1, -1);
            TextView label = text(e[0], Kido.condBold, 30, Kido.CREAM, 0.12f);
            label.setSingleLine(true);
            inputNameWidth = Kido.px(w - 170);
            fitLine(label, isInput ? inputNameWidth : Kido.px(w - 40));
            place(box, label, 24, 90, (int) w - 40, -1);
            TextView num = text(e[1], Kido.condBold, 150, Kido.GREEN, 0);
            num.setShadowLayer(Kido.px(18), 0, 0, Kido.withAlpha(Kido.GREEN, 0.55f));
            num.setGravity(Gravity.END);
            place(box, num, (int) w - 140, 0, 116, -1);
            SysIconView icon = new SysIconView(this,
                    isInput ? SysIconView.PORT : i == inputCount ? SysIconView.WIFI : SysIconView.GEAR);
            place(box, icon, 24, 158, (int) w - 48, 114);
            TextView ml = text(e[2], Kido.mono, 21, Kido.DIM, 0);
            place(box, ml, 24, 288, -1, -1);
            TextView mr = text(e[3], Kido.mono, 21, Kido.DIM, 0);
            mr.setGravity(Gravity.END);
            place(box, mr, (int) w / 2, 288, (int) w / 2 - 24, -1);

            final String inputId = e[4];
            final int idx = i;
            String[] status = {kanji, en, e[0] + " // " + e[2], e[3]};
            if (inputId != null) {
                inputMeta.put(inputId, mr);
                inputLabels.put(inputId, e[0]);
                inputNameViews.put(inputId, label);
                inputPortViews.put(inputId, ml);
                inputStatus.put(inputId, status);
            }
            if (i == n - 1) box.setOnLongClickListener(v -> {
                settingsMenu(v, 0, true);
                return true;
            });
            box.setTag(new Item(2, null, -1, status));
            box.setOnClickListener(v -> {
                if (inputId != null) openInput(inputId, e[0]);
                else if (idx == inputCount) openSystem(Settings.ACTION_WIFI_SETTINGS, "無線", str(R.string.opening_wifi));
                else openSystem(Settings.ACTION_SETTINGS, "設定", str(R.string.opening_settings));
            });
            box.setOnFocusChangeListener((v, has) -> {
                bg.setColor(has ? Kido.GREEN : Kido.PANEL);
                bg.setStroke(Kido.px(has ? 3 : 2), has ? Kido.FOCUS_RIM : Kido.LINE);
                int t = 0xFF021A0A;
                k.setTextColor(has ? t : Kido.AMBER);
                label.setTextColor(has ? t : Kido.CREAM);
                num.setTextColor(has ? t : Kido.GREEN);
                num.setShadowLayer(has ? 0 : Kido.px(18), 0, 0, Kido.withAlpha(Kido.GREEN, 0.55f));
                icon.setColor(has ? t : Kido.AMBER);
                ml.setTextColor(has ? t : Kido.DIM);
                mr.setTextColor(has ? t : Kido.DIM);
                v.animate().translationY(has ? -Kido.px(12) : 0).setDuration(300).setInterpolator(snap).start();
                if (has) focused(v);
            });
            place(z, box, 122 + i * (w + 24), 452, w, 330);
            sysViews.add(box);
        }

        LinearLayout strip = row();
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setBackground(box(Kido.PANEL, Kido.LINE, 2));
        strip.setPadding(Kido.px(28), 0, Kido.px(28), 0);
        toast = text("待機中   " + str(R.string.system_hint), Kido.mono, 25, Kido.INK, 0);
        strip.addView(toast);
        place(z, strip, 122, 830, 1676, 74);
        place(z, text("▲ 主要 " + str(R.string.zone_main_tab), Kido.condBold, 26, Kido.DIM, 0.14f), 122, 940, -1, -1);
    }

    /** Explicit moves at section edges, so the remote always lands where the arrows on screen point. */
    private void linkEdges() {
        for (View v : favViews) v.setId(View.generateViewId());
        for (View v : hexViews) v.setId(View.generateViewId());
        for (View v : sysViews) v.setId(View.generateViewId());
        for (int i = 0; i < favViews.size(); i++) {
            View f = favViews.get(i);
            f.setNextFocusUpId(f.getId());
            if (!sysViews.isEmpty()) f.setNextFocusDownId(sysViews.get(Math.min(i, sysViews.size() - 1)).getId());
        }
        if (!favViews.isEmpty()) {
            View first = favViews.get(0), last = favViews.get(favViews.size() - 1);
            first.setNextFocusLeftId(first.getId());
            last.setNextFocusRightId(hexViews.isEmpty() ? last.getId() : hexViews.get(0).getId());
        }
        // A long honeycomb runs down beside the inputs and settings, so every move inside a section is linked too.
        // Left to itself, Android picks the nearest view on the board, whichever section it is in.
        for (HexView h : hexViews) {
            int row = ((Item) h.getTag()).row;
            View above = nearestHex(h, row - 1), below = nearestHex(h, row + 1);
            if (above != null) h.setNextFocusUpId(above.getId());
            if (below != null) h.setNextFocusDownId(below.getId());
            // Up from the first row goes back to the main panels.
            if (row == 0) h.setNextFocusUpId(favViews.isEmpty() ? h.getId() : favViews.get(favViews.size() - 1).getId());
            boolean lastRow = hexViews.get(hexViews.size() - 1).getTag() == h.getTag()
                    || ((Item) hexViews.get(hexViews.size() - 1).getTag()).row == row;
            if (lastRow && !sysViews.isEmpty()) h.setNextFocusDownId(sysViews.get(sysViews.size() - 1).getId());
        }
        // Left and right follow reading order through the honeycomb: off the end of a row onto the start of
        // the next, and back. Left from the very first hex returns to the main panels; right from the last
        // one carries on into the inputs and settings.
        for (int i = 0; i < hexViews.size(); i++) {
            HexView h = hexViews.get(i);
            int row = ((Item) h.getTag()).row;
            boolean rowStart = i == 0 || ((Item) hexViews.get(i - 1).getTag()).row != row;
            boolean rowEnd = i == hexViews.size() - 1 || ((Item) hexViews.get(i + 1).getTag()).row != row;
            if (rowStart) {
                if (i > 0) h.setNextFocusLeftId(hexViews.get(i - 1).getId());
                else if (!favViews.isEmpty()) h.setNextFocusLeftId(favViews.get(favViews.size() - 1).getId());
            }
            if (rowEnd) {
                View next = i < hexViews.size() - 1 ? hexViews.get(i + 1) : sysViews.isEmpty() ? h : sysViews.get(0);
                h.setNextFocusRightId(next.getId());
            }
        }
        for (int i = 0; i < sysViews.size(); i++) {
            View s = sysViews.get(i);
            if (!favViews.isEmpty()) s.setNextFocusUpId(favViews.get(Math.min(i, favViews.size() - 1)).getId());
            s.setNextFocusDownId(s.getId());
            if (i > 0) s.setNextFocusLeftId(sysViews.get(i - 1).getId());
            if (i < sysViews.size() - 1) s.setNextFocusRightId(sysViews.get(i + 1).getId());
        }
        if (!sysViews.isEmpty()) {
            View first = sysViews.get(0);
            first.setNextFocusLeftId(hexViews.isEmpty() ? first.getId() : hexViews.get(hexViews.size() - 1).getId());
            View last = sysViews.get(sysViews.size() - 1);
            last.setNextFocusRightId(last.getId());
        }
    }

    /** The hex closest to this one, left to right, in the given row (the left one of two equally close), or null. */
    private View nearestHex(HexView from, int row) {
        int x = ((FrameLayout.LayoutParams) from.getLayoutParams()).leftMargin;
        View best = null;
        int bestGap = Integer.MAX_VALUE;
        for (HexView h : hexViews) {
            if (((Item) h.getTag()).row != row) continue;
            int gap = Math.abs(((FrameLayout.LayoutParams) h.getLayoutParams()).leftMargin - x);
            if (gap < bestGap) {
                best = h;
                bestGap = gap;
            }
        }
        return best;
    }

    private void buildHud() {
        FrameLayout hud = new FrameLayout(this);
        root.addView(hud, match());
        View mask = new View(this);
        mask.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Kido.VOID, Kido.VOID, Kido.VOID, 0x00040404}));
        place(hud, mask, 0, 0, 1920, 340);

        glow = new View(this);
        glowBg = new GradientDrawable();
        glowBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowBg.setColors(new int[]{Kido.withAlpha(plateColor, 0.34f), 0x00000000});
        glow.setBackground(glowBg);
        place(hud, glow, 880, -390, 1300, 1140);   // roomy enough for the strong glow to fade out inside it

        LinearLayout lab = row();
        lab.setGravity(Gravity.BOTTOM);
        TextView jp = text("現在時刻", Kido.mincho, 30, 0xFF120800, 0);
        jp.setBackgroundColor(Kido.INK);
        jp.setPadding(Kido.px(10), Kido.px(2), Kido.px(10), Kido.px(4));
        lab.addView(jp);
        lab.addView(gap(16));
        lab.addView(text(str(R.string.local_time), Kido.condBold, 26, Kido.INK, 0.12f));
        place(hud, lab, 100, 54, -1, -1);
        place(hud, new SegClockView(this), 86, 98, 680, 164);
        dateText = text(dateLine(), Kido.mono, 26, Kido.DIM, 0.06f);
        place(hud, dateText, 100, 268, -1, -1);

        dataLabels = text(str(R.string.data_labels), Kido.mono, 17, Kido.DIM, 0.06f);
        dataLabels.setLineSpacing(Kido.px(6), 1f);
        // The data block and the NOW PLAYING panel share one spot, as wide as the row of section tabs below it.
        // Its left edge keeps clear of the clock even at 12:59 PM, the clock's widest.
        place(hud, dataLabels, TAB_X + 18, 76, -1, -1);
        dataValues = text("", Kido.mono, 17, Kido.INK, 0.06f);
        dataValues.setLineSpacing(Kido.px(6), 1f);
        place(hud, dataValues, TAB_X + 148, 76, 220, -1);
        buildNowPlaying(hud);

        for (int i = 0; i < 3; i++) {
            FrameLayout tab = new FrameLayout(this);
            tabBg[i] = box(Kido.withAlpha(Kido.GREEN, 0.1f), Kido.withAlpha(Kido.GREEN, 0.45f), 2);
            tab.setBackground(tabBg[i]);
            tabText[i * 2] = text(TAB_KANJI[i], Kido.mincho, 22, Kido.withAlpha(Kido.LIME, 0.75f), 0);
            tabText[i * 2 + 1] = text(str(ZONE_TABS[i]), Kido.condBold, 22, Kido.withAlpha(Kido.LIME, 0.85f), 0.12f);
            place(tab, tabText[i * 2], 12, 6, -1, -1);
            place(tab, tabText[i * 2 + 1], 12, 38, -1, -1);
            place(hud, tab, TAB_X + i * TAB_STEP, 214, TAB_W, 74);
            tabBar[i] = new GlowView(this, Kido.px(12), false);
            tabBar[i].setColor(Kido.RED);
            place(hud, tabBar[i], TAB_X - 6 + i * TAB_STEP, 284, TAB_W + 12, 32);
        }

        plate = new FrameLayout(this);
        plateBg = new GradientDrawable();
        plateBg.setColor(plateColor);
        plate.setBackground(plateBg);
        plateKanji = text("映画", Kido.mincho, 104, 0xFF0A0505, 0);
        place(plate, plateKanji, 26, 6, 470, -1);
        plateEn = text(str(R.string.cat_film), Kido.condBold, 38, 0xFF0A0505, 0.1f);
        place(plate, plateEn, 30, 136, 470, -1);
        place(plate, new Stripes(this, 0x8C000000), 490, 0, 150, 196);
        plateHalo = new GlowView(this, Kido.px(60), false);
        // The view reaches 2x the blur radius past the plate, so the strong glow fades out before its edge.
        plateHalo.setPad(Kido.px(120));
        applyGlow();
        plateHalo.setColor(Kido.withAlpha(plateColor, 0.85f));
        place(hud, plateHalo, 1060, -70, 880, 436);
        place(hud, plate, 1180, 50, 640, 196);

        FrameLayout sub = new FrameLayout(this);
        subBg = box(0xE6040404, plateColor, 2);
        sub.setBackground(subBg);
        subLeft = text("", Kido.condBold, 30, Kido.CREAM, 0.1f);
        subLeft.setSingleLine(true);
        place(sub, subLeft, 22, 12, 470, -1);
        subRight = text(str(R.string.ready), Kido.mono, 22, Kido.DIM, 0);
        subRight.setGravity(Gravity.END);
        place(sub, subRight, 460, 18, 158, -1);
        place(hud, sub, 1180, 262, 640, 64);

        LinearLayout mark = row();
        mark.setGravity(Gravity.BOTTOM);
        mark.addView(text("起動", Kido.mincho, 24, Kido.DIM, 0));
        mark.addView(gap(10));
        mark.addView(text("KIDŌ", Kido.condBold, 22, Kido.DIM, 0.16f));
        mark.addView(gap(10));
        mark.addView(text("v" + versionName(), Kido.mono, 20, Kido.DIM, 0.08f));
        place(hud, mark, 100, 1046, -1, -1);
        ticker = text("", Kido.mono, 18, Kido.DIM, 0.06f);
        ticker.setSingleLine(true);
        place(hud, ticker, 430, 1050, 860, -1);
        footerZone = text("SEC-01 // " + str(ZONE_TABS[0]), Kido.mono, 20, Kido.DIM, 0.08f);
        footerZone.setGravity(Gravity.END);
        place(hud, footerZone, 1300, 1050, 520, -1);
        showTabs(0);
        showNowPlaying();
    }

    /**
     * The NOW PLAYING panel: 音楽 tag, title, artist and app, a seven-segment elapsed time, a play or pause mark
     * and a level meter, all in the playing app's color. It never takes focus by itself: Up from the main panels
     * moves onto it (see npKey), and holding OK on the playing app or the remote's own play/pause key work too.
     */
    private void buildNowPlaying(FrameLayout hud) {
        npPanel = new FrameLayout(this);
        npPanel.setFocusable(true);
        npBg = box(0xE6040404, Kido.LINE, 2);
        npPanel.setBackground(npBg);
        npAccent = new View(this);
        place(npPanel, npAccent, 0, 0, 6, 150);
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        npTag = text("音楽", Kido.mincho, 20, 0xFF120800, 0);
        npTagBg = new GradientDrawable();
        npTag.setBackground(npTagBg);
        npTag.setPadding(Kido.px(6), Kido.px(2), Kido.px(6), Kido.px(3));
        head.addView(npTag);
        head.addView(gap(8));
        npHead = text(str(R.string.now_playing), Kido.condBold, 18, Kido.INK, 0.12f);
        head.addView(npHead);
        place(npPanel, head, 18, 12, -1, -1);
        npState = text("", Kido.mincho, 18, Kido.DIM, 0);
        npState.setGravity(Gravity.END);
        place(npPanel, npState, NP_W - 100, 14, 84, -1);
        npTitle = text("", Kido.condBold, 30, Kido.CREAM, 0.04f);
        marquee(npTitle);
        place(npPanel, npTitle, 18, 46, NP_W - 34, -1);
        npArtist = text("", Kido.mono, 18, Kido.DIM, 0);
        marquee(npArtist);
        place(npPanel, npArtist, 18, 84, NP_W - 34, -1);
        // Elapsed / total time, then the play or pause mark and the meter in what's left of the row.
        npTime = new SegClockView(this, true);
        place(npPanel, npTime, 10, 106, 240, 40);
        npGlyph = new PlayGlyph(this);
        place(npPanel, npGlyph, 258, 116, 20, 20);
        npMeter = new PillsView(this, 9);
        place(npPanel, npMeter, 290, 114, NP_W - 306, 24);
        npPanel.setOnFocusChangeListener((v, has) -> {
            paintNowPlaying();
            // The tile glow comes back on its own when focus returns to a tile.
            if (has) for (GlowView g : zoneGlow) if (g != null) g.animate().alpha(0f).setDuration(200).start();
            if (has && SystemClock.uptimeMillis() - lastKeyAt < 400) beeps.tick();
        });
        npPanel.setVisibility(View.GONE);
        place(hud, npPanel, TAB_X, 56, NP_W, 150);
    }

    /**
     * A line that scrolls slowly, like a car stereo, when it's too long to fit: a pause at the start, a steady
     * scroll, then round again. Lines that fit stay still. With animations turned off on the TV it's cut short.
     */
    private static void marquee(TextView t) {
        t.setSingleLine(true);
        if (ValueAnimator.areAnimatorsEnabled()) {
            t.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            t.setMarqueeRepeatLimit(-1);
            t.setSelected(true);
        } else {
            t.setEllipsize(TextUtils.TruncateAt.END);
        }
    }

    /** Sets a line's text only when it changes, so a scrolling line isn't sent back to the start every second. */
    private static void setLine(TextView t, String s) {
        if (!s.contentEquals(t.getText())) t.setText(s);
    }

    /** Colors the panel: the app's color at rest, and KIDŌ's orange focus fill with dark text when focused. */
    private void paintNowPlaying() {
        boolean f = npPanel.isFocused();
        int dark = Kido.DARK_TEXT;
        npBg.setColor(f ? Kido.ORANGE : 0xE6040404);
        npBg.setStroke(Kido.px(f ? 3 : 2), f ? Kido.FOCUS_RIM : Kido.withAlpha(npColor, 0.55f));
        npAccent.setBackgroundColor(f ? dark : npColor);
        npTagBg.setColor(f ? dark : npColor);
        npTag.setTextColor(f ? Kido.ORANGE : 0xFF120800);
        npHead.setTextColor(f ? dark : Kido.INK);
        npState.setTextColor(f ? dark : Kido.DIM);
        npTitle.setTextColor(f ? dark : Kido.CREAM);
        npArtist.setTextColor(f ? dark : Kido.DIM);
        npTime.setColor(f ? dark : npColor);
        npGlyph.set(nowPlaying.playing(), f ? dark : npColor);
        // While focused, the artist line says what the keys do.
        setLine(npArtist, f ? str(R.string.np_hint) : npArtistLine);
    }

    /**
     * Keys while the panel has focus: OK plays or pauses, Left and Right skip tracks when the app allows it,
     * Down or Back go back to where focus came from.
     */
    private boolean npKey(KeyEvent e) {
        int k = e.getKeyCode();
        boolean press = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (press) {
                    nowPlaying.playPause();
                    beeps.tick();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (press && nowPlaying.skip(k == KeyEvent.KEYCODE_DPAD_RIGHT)) beeps.tick();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (press) leaveNowPlaying();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (e.getAction() == KeyEvent.ACTION_UP) leaveNowPlaying();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                return true;
            default:
                return false;
        }
    }

    /** Hands focus back to the panel it came from (or the first main panel). */
    private void leaveNowPlaying() {
        View back = npReturn != null && npReturn.isAttachedToWindow() ? npReturn : favViews.isEmpty() ? null : favViews.get(0);
        npReturn = null;
        if (back != null) back.requestFocus();
    }

    /** Shows what's playing, or the data block again when nothing is (or NOW PLAYING is off). */
    private void showNowPlaying() {
        if (npPanel == null) return;
        boolean show = prefs.getBoolean("nowplaying", false) && nowPlaying.active();
        // Music stopped while the panel had focus: hand focus back before it hides, so it doesn't land at random.
        if (!show && npPanel.hasFocus()) leaveNowPlaying();
        npPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        dataLabels.setVisibility(show ? View.INVISIBLE : View.VISIBLE);
        dataValues.setVisibility(show ? View.INVISIBLE : View.VISIBLE);
        handler.removeCallbacks(meterTick);
        if (!show) {
            npLast = null;
            return;
        }
        String pkg = nowPlaying.packageName();
        App app = appsByPkg.get(pkg);
        int color = app != null ? app.look.glow : Kido.Cat.MUSIC.color;
        String appName = app != null ? app.look.name : appLabel(pkg);
        String title = nowPlaying.title().toUpperCase(Locale.ROOT);
        String artist = nowPlaying.artist();
        setLine(npTitle, title);
        npArtistLine = (artist != null && !artist.isEmpty() ? artist + " // " : "") + appName.toUpperCase(Locale.ROOT);
        npColor = color;
        boolean playing = nowPlaying.playing();
        npState.setText(playing ? "再生中" : "一時停止");
        paintNowPlaying();
        long t = nowPlaying.elapsedSeconds();
        npTime.setVisibility(t >= 0 ? View.VISIBLE : View.INVISIBLE);
        if (t >= 0) npTime.showElapsed(t, nowPlaying.totalSeconds());
        if (playing) handler.post(meterTick);
        else npMeter.setLevel(0f);
        if (!title.equals(npLast)) {
            npLast = title;
            log(str(R.string.log_playing, title));
        }
    }

    /** The level meter is decoration: it moves while something plays, like a deck's meter would. */
    private final Runnable meterTick = new Runnable() {
        private final Random random = new Random();

        @Override
        public void run() {
            npMeter.setLevel(0.35f + random.nextFloat() * 0.6f);
            handler.postDelayed(this, 160);
        }
    };

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    // ---------------------------------------------------------------- focus

    static final class Item {
        final int zone, row;
        final App app;
        final String[] status;

        Item(int zone, App app, int row) {
            this(zone, app, row, null);
        }

        Item(int zone, App app, int row, String[] status) {
            this.zone = zone;
            this.app = app;
            this.row = row;
            this.status = status;
        }
    }

    private void focused(View v) {
        lastFocused = v;
        Item item = (Item) v.getTag();
        hiveMoved = item.zone == 1 && item.app != null && scrollHive(item.row, true);
        glowBehind(v);
        boolean byKey = SystemClock.uptimeMillis() - lastKeyAt < 400;
        boolean newZone = item.zone != zone;
        if (newZone) {
            if (byKey) beeps.section();
            moveTo(item.zone);
        } else if (byKey) {
            beeps.tick();
        }
        if (newZone || !holding) landedAt = SystemClock.uptimeMillis();
        // While an arrow is held, the status block waits until focus comes to rest, so it doesn't
        // flash through every app's color on the way past.
        handler.removeCallbacks(settle);
        if (holding) {
            pendingStatus = v;
            handler.postDelayed(settle, SETTLE_MS);
        } else {
            showStatus(v);
        }
    }

    private final Runnable settle = () -> {
        if (pendingStatus != null) showStatus(pendingStatus);
        pendingStatus = null;
    };

    private void showStatus(View v) {
        Item item = (Item) v.getTag();
        // The selection is its own field rather than a line in the log ring: the ring holds three lines and
        // the SYS-CHK tick writes into it, so a focus line was evicted within seconds and, behind a newer
        // SYS-CHK entry, read as the previous tile.
        String label = item.app != null
                ? "CH." + item.app.ch + " " + item.app.look.name.toUpperCase(Locale.ROOT)
                : item.status != null ? item.status[2] : "";
        if (!label.equals(focusLabel)) {
            focusLabel = label;
            renderTicker();
        }
        if (item.app != null) {
            App a = item.app;
            setStatus(a.look.kanji, a.look.category, a.look.name.toUpperCase(Locale.ROOT) + " // CH." + a.ch, str(R.string.ready), a.look.glow);
            if (item.zone == 0) {
                readCh.setText(a.ch);
                readUpdated.setText(updatedOn(a.pkg));
                readName.setText(str(R.string.launch_name, a.look.name.toUpperCase(Locale.ROOT)));
            } else {
                scrollLinkList(a);
                for (TextView r : linkRows) {
                    boolean on = r.getTag() == a;
                    r.setTextColor(on ? Kido.INK : Kido.DIM);
                    r.setText((on ? "▶ " : "  ") + "CH." + ((App) r.getTag()).ch + " " + ((App) r.getTag()).look.name.toUpperCase(Locale.ROOT));
                }
                detailHead.setText(str(R.string.link_ok, a.ch));
            }
        } else if (item.status != null) {
            int color = item.status[0].equals("入力") ? 0xFFB46CFF : item.status[0].equals("通信") ? Kido.GREEN : Kido.AMBER;
            setStatus(item.status[0], item.status[1], item.status[2], item.status[3], color);
        }
    }

    /** Moves the zone's glow behind the focused tile: orange for apps, green for inputs and settings. */
    private void glowBehind(View v) {
        Item item = (Item) v.getTag();
        for (int i = 0; i < 3; i++) if (i != item.zone) zoneGlow[i].animate().alpha(0f).setDuration(200).start();
        GlowView g = zoneGlow[item.zone];
        FrameLayout.LayoutParams vp = (FrameLayout.LayoutParams) v.getLayoutParams();
        FrameLayout.LayoutParams gp = (FrameLayout.LayoutParams) g.getLayoutParams();
        // Pad by 2x the blur radius so the halo has room to finish: the view grows, the core stays the
        // tile, and a shadow blur spreads about twice its radius, so this is where the clipped edge was.
        int pad = Kido.px(88);
        int lift = item.zone == 1 ? 0 : Kido.px(12);
        g.setPad(pad);
        g.setSpread(1f);
        if (gp.width != vp.width + pad * 2 || gp.height != vp.height + pad * 2) {
            gp.width = vp.width + pad * 2;
            gp.height = vp.height + pad * 2;
            g.setLayoutParams(gp);
        }
        g.setColor(Kido.withAlpha(item.zone == 2 ? Kido.GREEN : Kido.ORANGE, 0.7f));
        float gx = vp.leftMargin - pad;
        float gy = vp.topMargin - pad - lift + (item.zone == 1 ? -Kido.px(hiveTop * HEX_PITCH) : 0);
        if (moving != null) g.setColor(Kido.withAlpha(Kido.WARN, 0.85f));
        if (g.getAlpha() > 0.05f) {
            // The glow slides straight from the last tile to the new one, diagonals included, moving X and Y
            // together (and with the honeycomb when it scrolls). While moving an app its alpha pulses instead.
            android.view.ViewPropertyAnimator a = g.animate().translationX(gx).translationY(gy)
                    .setDuration(hiveMoved ? 340 : 240).setInterpolator(fluid);
            if (moving == null) a.alpha(1f);
            a.start();
            return;
        }
        g.animate().cancel();
        g.setTranslationX(gx);
        g.setTranslationY(gy);
        g.animate().alpha(1f).setDuration(220).start();
    }

    /**
     * Slides the honeycomb so the focused row is fully on screen: two rows show at a time, the rows above
     * fade out under the section title and the ones below wait off screen, with a hint that there are more.
     */
    private boolean scrollHive(int row, boolean animate) {
        if (hexViews.isEmpty()) return false;
        int lastRow = ((Item) hexViews.get(hexViews.size() - 1).getTag()).row;
        int top = Math.max(0, Math.min(row - 1, lastRow - 1));
        boolean moved = top != hiveTop;
        hiveTop = top;
        float shift = -Kido.px(top * HEX_PITCH);
        for (HexView h : hexViews) {
            int r = ((Item) h.getTag()).row;
            float alpha = r >= top && r <= top + 1 ? 1f : 0f;
            if (animate) {
                h.animate().translationX(0).translationY(shift).alpha(alpha).setDuration(340)
                        .setInterpolator(fluid).withLayer().start();
            } else {
                h.setTranslationX(0);
                h.setTranslationY(shift);
                h.setAlpha(alpha);
            }
        }
        if (hiveMore != null) {
            boolean above = top > 0, below = top + 1 < lastRow;
            hiveMore.setText(above || below ? (above ? "▲ " : "") + (below ? "▼ " : "") + str(R.string.more_channels) : "");
        }
        return moved;
    }

    /** Keeps the focused channel inside the link status list, with a line of context above and below. */
    private void scrollLinkList(App a) {
        if (linkList == null || linkBox == null || linkRows.isEmpty()) return;
        int rowH = linkRows.get(0).getHeight();
        int boxH = linkBox.getHeight();
        if (rowH <= 0 || boxH <= 0) return;
        int visible = Math.max(1, boxH / rowH);
        int n = linkRows.size();
        int i = 0;
        while (i < n && linkRows.get(i).getTag() != a) i++;
        if (i >= n || n <= visible) {
            linkTop = 0;
        } else {
            if (i < linkTop + 1) linkTop = i - 1;
            if (i > linkTop + visible - 2) linkTop = i - visible + 2;
            linkTop = Math.max(0, Math.min(linkTop, n - visible));
        }
        linkList.animate().translationY(-linkTop * rowH).setDuration(260).setInterpolator(fluid).start();
    }

    private void moveTo(int z) {
        zone = z;
        board.animate().translationX(-Kido.px(ZONES[z][0])).translationY(-Kido.px(ZONES[z][1]))
                .setDuration(620).setInterpolator(fluid).start();
        showTabs(z);
        footerZone.setText("SEC-0" + (z + 1) + " // " + str(ZONE_TABS[z]));
        log(str(R.string.log_sector, z + 1, str(ZONE_TITLES[z])));
        // Draw the section in as the pan settles; a newer move cancels it.
        handler.removeCallbacks(arrive);
        handler.postDelayed(arrive, 420);
    }

    private final Runnable arrive = () -> intro(zone);

    /** Draws a section in: the frame traces itself, the accent bar extends and the header count runs up. */
    private void intro(int z) {
        if (zoneFrames[z] == null) return;
        zoneFrames[z].trace(620);
        View a = zoneAccents[z];
        a.setScaleX(0f);
        a.animate().scaleX(1f).setDuration(560).setInterpolator(snap).start();
        TextView tag = zoneTags[z];
        if (tag == null) return;
        String format = zoneTagFormat[z];
        ValueAnimator count = ValueAnimator.ofInt(0, zoneTagCount[z]);
        count.setDuration(520);
        count.addUpdateListener(v -> tag.setText(String.format(Locale.ROOT, format, (int) v.getAnimatedValue())));
        count.start();
    }

    /** A section header count, e.g. CHANNELS // 07 ONLINE, which runs up from zero when the section draws in. */
    private TextView counter(int z, String format, int count) {
        TextView t = text(String.format(Locale.ROOT, format, count), Kido.mono, 22, Kido.DIM, 0.08f);
        zoneTags[z] = t;
        zoneTagFormat[z] = format;
        zoneTagCount[z] = count;
        return t;
    }

    private void showTabs(int z) {
        for (int i = 0; i < 3; i++) {
            boolean on = i == z;
            tabBg[i].setColor(on ? Kido.withAlpha(Kido.RED, 0.18f) : Kido.withAlpha(Kido.GREEN, 0.1f));
            tabBg[i].setStroke(Kido.px(2), on ? Kido.RED : Kido.withAlpha(Kido.GREEN, 0.45f));
            tabText[i * 2].setTextColor(on ? Kido.RED : Kido.withAlpha(Kido.LIME, 0.75f));
            tabText[i * 2 + 1].setTextColor(on ? Kido.RED : Kido.withAlpha(Kido.LIME, 0.85f));
            tabBar[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }
    }

    /** Long names are shortened with "…" before the " // CH.xx" part, so the status line stays on one line. */
    private String fitStatus(String s) {
        int max = Kido.px(428);
        android.text.TextPaint p = subLeft.getPaint();
        if (p.measureText(s) <= max) return s;
        int cut = s.lastIndexOf(" // ");
        String tail = cut > 0 ? s.substring(cut) : "";
        String head = cut > 0 ? s.substring(0, cut) : s;
        while (head.length() > 1 && p.measureText(head.trim() + "…" + tail) > max) head = head.substring(0, head.length() - 1);
        return head.trim() + "…" + tail;
    }

    private void setStatus(String kanji, String en, String left, String right, int color) {
        if (!kanji.equals(plateKanji.getText().toString()) || !en.equals(plateEn.getText().toString())) {
            plateKanji.setText(kanji);
            plateEn.setText(en);
            plateKanji.setAlpha(0f);
            plateKanji.setTranslationX(-Kido.px(14));
            plateKanji.animate().alpha(1f).translationX(0).setDuration(300).start();
        }
        subLeft.setText(fitStatus(left));
        subRight.setText(right);
        if (color == plateColor) return;
        ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), plateColor, color);
        anim.setDuration(450);
        anim.addUpdateListener(a -> {
            int c = (int) a.getAnimatedValue();
            plateBg.setColor(c);
            plateHalo.setColor(Kido.withAlpha(c, 0.85f));
            subBg.setStroke(Kido.px(2), c);
            glowBg.setColors(new int[]{Kido.withAlpha(c, 0.34f), 0x00000000});
        });
        anim.start();
        plateColor = color;
    }

    // ---------------------------------------------------------------- actions

    private void launch(App app) {
        launch.removeAllViews();
        int glowColor = app.look.glow;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView bits = text(randomBits(160), Kido.mono, 18, Kido.withAlpha(glowColor, 0.6f), 0);
        bits.setSingleLine(true);
        col.addView(bits);
        col.addView(glowRule(glowColor));

        LinearLayout body = row();
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(0, Kido.px(30), 0, Kido.px(26));
        // Title-card type: heavy white Mincho, squeezed narrow and set big.
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = row();
        top.setGravity(Gravity.BOTTOM);
        TextView stamp = text("起動", Kido.mincho, 230, 0xFFFFFFFF, 0);
        stamp.setTextScaleX(0.78f);
        stamp.setShadowLayer(Kido.px(26), 0, 0, Kido.withAlpha(glowColor, 0.7f));
        top.addView(stamp);
        top.addView(gap(30));
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(0, 0, 0, Kido.px(30));
        TextView circuit = text("第" + app.ch + "回線", Kido.mincho, 64, 0xFFFFFFFF, 0);
        circuit.setTextScaleX(0.8f);
        side.addView(circuit);
        side.addView(text(str(R.string.launch_sequence, app.look.category), Kido.condBold, 30, glowColor, 0.16f));
        top.addView(side);
        left.addView(top);
        TextView name = text(app.look.name.toUpperCase(Locale.ROOT), Kido.mincho, 130, 0xFFFFFFFF, 0);
        name.setTextScaleX(0.82f);
        name.setSingleLine(true);
        fitWords(name, Kido.px(960));
        left.addView(name);
        body.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout ladder = new LinearLayout(this);
        ladder.setOrientation(LinearLayout.VERTICAL);
        List<View> slots = new ArrayList<>();
        List<TextView> states = new ArrayList<>();
        String[] phases = getResources().getStringArray(R.array.launch_phases);
        for (String p : phases) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(text(p, Kido.condBold, 22, glowColor, 0.12f), new LinearLayout.LayoutParams(Kido.px(130), -2));
            View slot = new View(this);
            GradientDrawable sd = new GradientDrawable();
            sd.setCornerRadius(Kido.px(11));
            sd.setColor(0xFF3A0006);
            slot.setBackground(sd);
            r.addView(slot, new LinearLayout.LayoutParams(0, Kido.px(22), 1f));
            TextView st = text(str(R.string.phase_wait), Kido.mono, 20, Kido.withAlpha(glowColor, 0.4f), 0);
            r.addView(st, new LinearLayout.LayoutParams(Kido.px(80), -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = Kido.px(9);
            ladder.addView(r, lp);
            slots.add(slot);
            states.add(st);
        }
        body.addView(ladder, new LinearLayout.LayoutParams(Kido.px(520), -2));
        col.addView(body);
        col.addView(glowRule(glowColor));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Kido.px(1520), -2, Gravity.CENTER);
        launch.addView(col, lp);
        unclip(stamp);
        launch.setVisibility(View.VISIBLE);
        launch.setAlpha(0f);
        launch.animate().alpha(1f).setDuration(150).start();
        beeps.launch();
        log(str(R.string.log_launch, app.ch, app.look.name.toUpperCase(Locale.ROOT)));

        for (int i = 0; i < phases.length; i++) {
            final int k = i;
            handler.postDelayed(() -> {
                ((GradientDrawable) slots.get(k).getBackground()).setColor(Kido.GREEN);
                states.get(k).setText("  OK");
                states.get(k).setTextColor(Kido.GREEN);
            }, 90L + i * 70L);
        }
        handler.postDelayed(() -> open(app.launch), 90L + phases.length * 70L + 120L);
    }

    private void openInput(String inputId, String label) {
        flashToast("切替", str(R.string.switching_to, label) + " ...");
        Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
        open(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.cursor.item/channel"));
    }

    private void openSystem(String action, String kanji, String message) {
        flashToast(kanji, message + " ...");
        open(new Intent(action));
    }

    private void flashToast(String kanji, String message) {
        toast.setText(kanji + "   " + message);
        if (menuNote != null) menuNote.setText(message);
    }

    private void open(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            launch.setVisibility(View.GONE);
            Toast.makeText(this, R.string.cant_open, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- lifecycle and keys

    private final Runnable goIdle = () -> {
        idle = true;
        setStatus("待機", str(R.string.standby), str(R.string.standby_detail), str(R.string.idle), Kido.AMBER);
        log(str(R.string.standby_detail));
    };

    private static final long HOLD_BACK_MS = 480;
    private boolean backDown, backHeld;

    private final Runnable holdBack = this::openByHold;

    private void openByHold() {
        backDown = false;
        if (!resumed || boot != null || menu != null || moving != null
                || alert.getVisibility() == View.VISIBLE || launch.getVisibility() == View.VISIBLE) return;
        backHeld = true;
        settingsMenu(getCurrentFocus(), 0, true);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        handler.removeCallbacks(goIdle);
        handler.postDelayed(goIdle, IDLE_MS);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN, up = event.getAction() == KeyEvent.ACTION_UP;
        if (down) lastKeyAt = SystemClock.uptimeMillis();
        if (boot != null) {
            if (up) endBoot();
            return true;
        }
        boolean back = event.getKeyCode() == KeyEvent.KEYCODE_BACK;
        if (back && up) {
            handler.removeCallbacks(holdBack);
            if (backHeld) {         // letting go of the press that opened the options panel must not close it
                backHeld = false;
                return true;
            }
        }
        if (menu != null && back) {
            if (up) closeMenu();
            return true;
        }
        if (moving != null && menu == null) {
            int k = event.getKeyCode();
            if (isArrow(k)) {
                long now = SystemClock.uptimeMillis();
                if (down && (event.getRepeatCount() == 0 || now - lastMoveAt >= HOLD_STEP_MS * 2)) {
                    lastMoveAt = now;
                    if (swapAt >= 0) swapStep(k);
                    else moveStep(k);
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_BACK) {
                if (up) finishMove(k != KeyEvent.KEYCODE_BACK);
                return true;
            }
        }
        if (idle && down) {
            idle = false;
            if (lastFocused != null && getCurrentFocus() != npPanel) focused(lastFocused);
        }
        if (alert.getVisibility() == View.VISIBLE) {
            int k = event.getKeyCode();
            boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER;
            if (ok || k == KeyEvent.KEYCODE_BACK) {
                if (up) {
                    String id = alertInput;
                    hideAlert.run();
                    if (ok) openInput(id, inputLabels.get(id));
                }
                return true;
            }
        }
        if (launch.getVisibility() == View.VISIBLE) return true;    // ignore keys during the launch sequence
        View cur = getCurrentFocus();
        // A short Back acts when it's let go; held, it opens the options panel from anywhere.
        if (back) {
            if (down && event.getRepeatCount() == 0) {
                backDown = true;
                handler.postDelayed(holdBack, HOLD_BACK_MS);
            } else if (up && backDown) {
                backDown = false;
                if (cur == npPanel) leaveNowPlaying();
                else onBackPressed();
            }
            return true;
        }
        if (cur == npPanel && npKey(event)) return true;
        // Up from the main panels reaches the NOW PLAYING panel when it shows; otherwise Up there does nothing.
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && npPanel.getVisibility() == View.VISIBLE
                && cur != null && favViews.contains(cur)) {
            if (down && event.getRepeatCount() == 0) {
                npReturn = cur;
                npPanel.requestFocus();
            }
            return true;
        }
        if (isArrow(event.getKeyCode())) {
            if (up) {
                holding = false;
                handler.removeCallbacks(settle);
                settle.run();
            } else if (down && event.getRepeatCount() > 0) {
                holding = true;
                if (!holdStepAllowed(event.getKeyCode())) return true;
                lastMoveAt = SystemClock.uptimeMillis();
            } else if (down) {
                holding = false;
                lastMoveAt = SystemClock.uptimeMillis();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private static boolean isArrow(int key) {
        return key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
                || key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    /**
     * Held arrows step about eight times a second, and stop briefly at the edge of a section so the pan
     * can catch up before carrying on into the next one. A fresh press is never held back.
     */
    private boolean holdStepAllowed(int key) {
        long now = SystemClock.uptimeMillis();
        if (now - lastMoveAt < HOLD_STEP_MS) return false;
        View cur = getCurrentFocus();
        if (cur == null || !(cur.getTag() instanceof Item)) return true;
        int dir = key == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : key == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT
                : key == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN;
        View next = cur.focusSearch(dir);
        boolean crossing = next != null && next.getTag() instanceof Item && ((Item) next.getTag()).zone != ((Item) cur.getTag()).zone;
        if (crossing && now - Math.max(landedAt, lastMoveAt) < EDGE_PAUSE_MS) return false;
        return true;
    }

    @Override
    public void onBackPressed() {
        // Home has nowhere to go back to: Back returns to the main panels instead.
        if (zone != 0 && !favViews.isEmpty()) favViews.get(0).requestFocus();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Pressing Home while already home: back to the first panel.
        if (!favViews.isEmpty()) favViews.get(0).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(goIdle, IDLE_MS);
        handler.post(dataTick);
        launch.setVisibility(View.GONE);
        hideAlert.run();
        if (prefs.getBoolean("nowplaying", false)) nowPlaying.start();
        if (appsChanged) {
            appsChanged = false;
            Item last = lastFocused != null ? (Item) lastFocused.getTag() : null;
            rebuild(last != null && last.app != null ? last.app.pkg : null);
        } else if (lastFocused != null) {
            lastFocused.requestFocus();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        backDown = backHeld = false;
        handler.removeCallbacks(holdBack);
        handler.removeCallbacks(goIdle);
        handler.removeCallbacks(dataTick);
        handler.removeCallbacks(meterTick);
        nowPlaying.stop();
        super.onPause();
    }

    // ---------------------------------------------------------------- pinned apps and options

    /** The apps pinned to the main panels. First run starts from Kido.FAVORITES, topped up to five. */
    private List<String> pins(List<App> apps) {
        String saved = prefs.getString("pins", null);
        if (saved != null) return saved.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(saved.split(",")));
        List<String> out = new ArrayList<>();
        for (String pkg : Kido.FAVORITES) {
            for (App a : apps) if (a.pkg.equals(pkg)) out.add(pkg);
        }
        for (App a : apps) if (out.size() < 5 && !out.contains(a.pkg)) out.add(a.pkg);
        savePins(out);
        return out;
    }

    private List<String> savedOrder() {
        String saved = prefs.getString("order", "");
        return saved.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(saved.split(",")));
    }

    private void saveOrder() {
        List<String> out = new ArrayList<>();
        for (HexView h : hexViews) out.add(((Item) h.getTag()).app.pkg);
        prefs.edit().putString("order", TextUtils.join(",", out)).apply();
    }

    private void savePins(List<String> pins) {
        prefs.edit().putString("pins", TextUtils.join(",", pins)).apply();
    }

    private List<String> shownPins() {
        List<String> out = new ArrayList<>();
        for (View v : favViews) out.add(((Item) v.getTag()).app.pkg);
        return out;
    }

    private final List<TextView> hints = new ArrayList<>();

    private TextView hint() {
        TextView t = text(str(R.string.hold_ok_options), Kido.mono, 20, Kido.DIM, 0.08f);
        hints.add(t);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    /** Hold OK on an app: move it, pin or unpin it, or open its system info page. Back closes. */
    private void openMenu(View origin, App app, boolean pinned) {
        List<String> pins = shownPins();
        int at = pins.indexOf(app.pkg);
        List<String[]> rows = new ArrayList<>();
        if (nowPlaying.active() && app.pkg.equals(nowPlaying.packageName())) {
            rows.add(new String[]{"再生", str(nowPlaying.playing() ? R.string.menu_pause : R.string.menu_play), "playpause"});
        }
        if (pinned ? pins.size() > 1 : hexViews.size() > 1) rows.add(new String[]{"移動", str(R.string.menu_move), "move"});
        if (pinned) {
            rows.add(new String[]{"解除", str(R.string.menu_unpin), "unpin"});
        } else if (pins.size() < 5) {
            rows.add(new String[]{"固定", str(R.string.menu_pin), "pin"});
        } else {
            App last = ((Item) favViews.get(favViews.size() - 1).getTag()).app;
            rows.add(new String[]{"固定", str(R.string.menu_pin_replaces, last.look.name.toUpperCase(Locale.ROOT)), "pin"});
        }
        rows.add(new String[]{"情報", str(R.string.menu_info), "info"});
        showMenu(origin, "CH." + app.ch + " // " + app.look.name.toUpperCase(Locale.ROOT), rows,
                action -> menuAction(action, app, at));
        log(str(R.string.log_options, app.ch, app.look.name.toUpperCase(Locale.ROOT)));
    }

    /** One row of the options panel: every choice is on screen, and the one in use is lit. */
    private static final class Setting {
        final String kanji, name, about;
        final String[] choices;
        final IntSupplier at;       // read again after every change, because a change can be refused
        final IntConsumer set;

        Setting(String kanji, String name, String about, String[] choices, IntSupplier at, IntConsumer set) {
            this.kanji = kanji;
            this.name = name;
            this.about = about;
            this.choices = choices;
            this.at = at;
            this.set = set;
        }
    }

    /**
     * The options panel: hold Back anywhere, or hold OK on Settings. Left and Right pick a choice, OK steps to the
     * next one, and the panel stays open until Back.
     */
    private void settingsMenu(View origin, int focusRow, boolean fade) {
        String[] onOff = {str(R.string.opt_on), str(R.string.opt_off)};
        List<Setting> settings = new ArrayList<>();
        settings.add(new Setting("音響", str(R.string.opt_sound), str(R.string.about_sound), onOff, () -> beeps.isOn() ? 0 : 1, i -> toggleSound()));
        settings.add(new Setting("入力", str(R.string.opt_input), str(R.string.about_input), onOff, () -> inputKeyOn() ? 0 : 1, i -> toggleInputKey()));
        settings.add(new Setting("音楽", str(R.string.now_playing), str(R.string.about_np), onOff,
                () -> prefs.getBoolean("nowplaying", false) ? 0 : 1, i -> toggleNowPlaying()));
        settings.add(new Setting("標章", str(R.string.opt_logos), str(R.string.about_logos), onOff,
                () -> prefs.getBoolean("logos", true) ? 0 : 1, i -> {
            // Logos on the main panels and the honeycomb, or the original names.
            prefs.edit().putBoolean("logos", i == 0).apply();
            log(str(i == 0 ? R.string.log_logos_on : R.string.log_logos_off));
            rebuildUnderMenu(3);
        }));
        settings.add(new Setting("発光", str(R.string.opt_glow), str(R.string.about_glow),
                new String[]{str(R.string.opt_strong), str(R.string.opt_soft)},
                () -> prefs.getBoolean("softglow", false) ? 1 : 0, i -> {
            prefs.edit().putBoolean("softglow", i == 1).apply();
            log(str(i == 1 ? R.string.log_glow_soft : R.string.log_glow_strong));
            applyGlow();
        }));
        String[] themes = getResources().getStringArray(R.array.theme_names);
        settings.add(new Setting(Kido.THEME_KANJI[Kido.theme], str(R.string.opt_theme), str(R.string.about_theme), themes,
                () -> Kido.theme, i -> {
            prefs.edit().putInt("theme", i).apply();
            Kido.applyTheme(i);
            log(str(R.string.log_theme, themes[i]));
            rebuildUnderMenu(5);
        }));

        LinearLayout panel = menuPanel(origin, "KIDŌ v" + versionName() + " // GLIDIAN.DEV");
        List<View> options = new ArrayList<>();
        for (Setting s : settings) options.add(settingRow(panel, s));
        options.add(actionRow(panel, "設定", str(R.string.opt_tv_settings), str(R.string.about_tv_settings), () -> {
            closeMenu();
            openSystem(Settings.ACTION_SETTINGS, "設定", str(R.string.opening_settings));
        }));
        // What the row is for, then what a change did or still needs (a permission, an adb command).
        menuNote = text("", Kido.mono, 20, Kido.INK, 0.04f);
        menuNote.setPadding(0, Kido.px(18), 0, 0);
        menuNote.setMinLines(2);
        panel.addView(menuNote);
        showPanel(panel, 960, options, focusRow, fade);
    }

    private View settingRow(LinearLayout panel, Setting s) {
        LinearLayout o = row();
        GradientDrawable bg = menuRow(o);
        TextView k = text(s.kanji, Kido.mincho, 32, Kido.AMBER, 0);
        TextView name = text(s.name, Kido.condBold, 30, Kido.CREAM, 0.12f);
        o.addView(k);
        o.addView(gap(18));
        o.addView(name);
        o.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView[] picks = new TextView[s.choices.length];
        for (int i = 0; i < picks.length; i++) {
            picks[i] = text(s.choices[i], Kido.condBold, 24, Kido.DIM, 0.1f);
            picks[i].setGravity(Gravity.CENTER);
            picks[i].setMinWidth(Kido.px(88));
            picks[i].setPadding(Kido.px(16), Kido.px(8), Kido.px(16), Kido.px(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = Kido.px(8);
            o.addView(picks[i], lp);
        }
        Runnable paint = () -> {
            boolean f = o.isFocused();
            int at = s.at.getAsInt();
            bg.setColor(f ? Kido.ORANGE : Kido.PANEL);
            bg.setStroke(Kido.px(2), f ? Kido.FOCUS_RIM : Kido.LINE);
            k.setTextColor(f ? Kido.DARK_TEXT : Kido.AMBER);
            name.setTextColor(f ? Kido.DARK_TEXT : Kido.CREAM);
            for (int i = 0; i < picks.length; i++) {
                boolean on = i == at;
                picks[i].setBackground(on ? box(f ? Kido.DARK_TEXT : Kido.AMBER, 0, 0) : null);
                picks[i].setTextColor(on ? (f ? Kido.INK : Kido.DARK_TEXT) : f ? Kido.withAlpha(Kido.DARK_TEXT, 0.6f) : Kido.DIM);
            }
            o.setContentDescription(s.name + ": " + s.choices[at]);
        };
        IntConsumer pick = i -> {
            if (i < 0 || i >= picks.length || i == s.at.getAsInt()) return;
            s.set.accept(i);
            beeps.tick();
            if (o.isAttachedToWindow()) paint.run();
        };
        o.setOnFocusChangeListener((v, has) -> {
            paint.run();
            if (has && menuNote != null) menuNote.setText(s.about);
            if (has && SystemClock.uptimeMillis() - lastKeyAt < 400) beeps.tick();
        });
        o.setOnClickListener(v -> pick.accept((s.at.getAsInt() + 1) % picks.length));
        o.setOnKeyListener((v, key, e) -> {
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                pick.accept(s.at.getAsInt() + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1));
            }
            return true;
        });
        paint.run();
        return addMenuRow(panel, o);
    }

    /** Logos and themes redraw the whole screen: do that behind the panel, and stay on the same tile and row. */
    private void rebuildUnderMenu(int row) {
        View was = menuOrigin;
        Item it = was != null && was.getTag() instanceof Item ? (Item) was.getTag() : null;
        int sys = sysViews.indexOf(was);
        build();
        View target = it != null && it.app != null ? appView(it.app.pkg)
                : sys >= 0 && sys < sysViews.size() ? sysViews.get(sys) : null;
        if (target == null && !favViews.isEmpty()) target = favViews.get(0);
        if (target != null) landOn(target);
        settingsMenu(target, row, false);
    }

    /** The glow around and behind the status plate: strong, or tighter with the Glow setting on soft. */
    private void applyGlow() {
        boolean soft = prefs.getBoolean("softglow", false);
        plateHalo.setSpread(soft ? 0.5f : 1f);
        glowBg.setGradientRadius(Kido.px(soft ? 460 : 560));
        glow.invalidate();
    }

    /** A small menu over the screen. Each row is {kanji, label, action}; focus stays inside until Back. */
    private void showMenu(View origin, String subtitle, List<String[]> rows, Consumer<String> pick) {
        LinearLayout panel = menuPanel(origin, subtitle);
        List<View> options = new ArrayList<>();
        for (String[] r : rows) options.add(actionRow(panel, r[0], r[1], null, () -> pick.accept(r[2])));
        showPanel(panel, 720, options, 0, true);
    }

    private LinearLayout menuPanel(View origin, String subtitle) {
        menuOrigin = origin;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(box(0xFF050403, Kido.AMBER, 2));
        panel.setPadding(Kido.px(34), Kido.px(26), Kido.px(34), Kido.px(30));
        LinearLayout head = row();
        head.setGravity(Gravity.BOTTOM);
        head.addView(text("操作", Kido.mincho, 58, Kido.AMBER, 0));
        head.addView(gap(16));
        head.addView(text(str(R.string.options), Kido.condBold, 34, Kido.INK, 0.16f));
        panel.addView(head);
        TextView sub = text(subtitle, Kido.mono, 24, Kido.DIM, 0.06f);
        sub.setPadding(0, Kido.px(6), 0, Kido.px(18));
        panel.addView(sub);
        return panel;
    }

    /** The look every menu row shares; returns its background, which turns orange with focus. */
    private GradientDrawable menuRow(LinearLayout o) {
        o.setGravity(Gravity.CENTER_VERTICAL);
        o.setFocusable(true);
        o.setClickable(true);
        o.setPadding(Kido.px(20), 0, Kido.px(20), 0);
        GradientDrawable bg = box(Kido.PANEL, Kido.LINE, 2);
        o.setBackground(bg);
        return bg;
    }

    private View addMenuRow(LinearLayout panel, View o) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Kido.px(70));
        lp.topMargin = Kido.px(12);
        panel.addView(o, lp);
        o.setId(View.generateViewId());
        return o;
    }

    private View actionRow(LinearLayout panel, String kanji, String label, String about, Runnable action) {
        LinearLayout o = row();
        GradientDrawable bg = menuRow(o);
        TextView k = text(kanji, Kido.mincho, 32, Kido.AMBER, 0);
        TextView en = text(label, Kido.condBold, 30, Kido.CREAM, 0.12f);
        o.addView(k);
        o.addView(gap(18));
        o.addView(en);
        o.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? Kido.ORANGE : Kido.PANEL);
            bg.setStroke(Kido.px(2), has ? Kido.FOCUS_RIM : Kido.LINE);
            k.setTextColor(has ? Kido.DARK_TEXT : Kido.AMBER);
            en.setTextColor(has ? Kido.DARK_TEXT : Kido.CREAM);
            if (has && about != null) menuNote.setText(about);
            if (has && SystemClock.uptimeMillis() - lastKeyAt < 400) beeps.tick();
        });
        o.setOnClickListener(v -> action.run());
        return addMenuRow(panel, o);
    }

    /** Puts a finished panel over the screen. Focus moves up and down its rows and can't leave them. */
    private void showPanel(LinearLayout panel, int width, List<View> options, int focusRow, boolean fade) {
        for (int i = 0; i < options.size(); i++) {
            View o = options.get(i);
            o.setNextFocusLeftId(o.getId());
            o.setNextFocusRightId(o.getId());
            o.setNextFocusUpId(options.get(Math.max(0, i - 1)).getId());
            o.setNextFocusDownId(options.get(Math.min(options.size() - 1, i + 1)).getId());
        }
        menu = new FrameLayout(this);
        menu.setBackgroundColor(0xD9000000);
        menu.addView(panel, new FrameLayout.LayoutParams(Kido.px(width), -2, Gravity.CENTER));
        root.addView(menu, root.indexOfChild(scan), match());
        if (fade) {
            menu.setAlpha(0f);
            menu.animate().alpha(1f).setDuration(150).start();
        }
        options.get(focusRow).requestFocus();
    }

    private void closeMenu() {
        if (menu == null) return;
        root.removeView(menu);
        menu = null;
        menuNote = null;
        if (menuOrigin != null) menuOrigin.requestFocus();
    }

    private void menuAction(String action, App app, int at) {
        List<String> pins = shownPins();
        switch (action) {
            case "move":
                closeMenu();
                startMove(app);
                return;
            case "playpause":
                closeMenu();
                nowPlaying.playPause();
                return;
            case "left":
                Collections.swap(pins, at, at - 1);
                break;
            case "right":
                Collections.swap(pins, at, at + 1);
                break;
            case "unpin":
                pins.remove(app.pkg);
                break;
            case "pin":
                if (pins.size() >= 5) pins.remove(pins.size() - 1);
                pins.add(app.pkg);
                break;
            default:
                closeMenu();
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg)));
                return;
        }
        savePins(pins);
        log(str(action.equals("unpin") ? R.string.log_unpinned : action.equals("pin") ? R.string.log_pinned : R.string.log_moved,
                app.look.name.toUpperCase(Locale.ROOT)));
        rebuild(app.pkg);
    }

    /** Rebuilds the whole screen (after pins or installed apps change) and puts focus back on an app if it can. */
    private void rebuild(String focusPkg) {
        build();
        if (focusPkg == null) return;
        View target = appView(focusPkg);
        if (target != null) landOn(target);
    }

    private View appView(String pkg) {
        for (HexView h : hexViews) if (((Item) h.getTag()).app.pkg.equals(pkg)) return h;
        for (View v : favViews) if (((Item) v.getTag()).app.pkg.equals(pkg)) return v;
        return null;
    }

    /** Focuses a tile right after a rebuild, with the screen already on its section. */
    private void landOn(View target) {
        Item it = (Item) target.getTag();
        if (it.zone != zone) {
            // Stay on the section the app is in, without panning over from the main panels.
            zone = it.zone;
            board.animate().cancel();
            board.setTranslationX(-Kido.px(ZONES[zone][0]));
            board.setTranslationY(-Kido.px(ZONES[zone][1]));
            showTabs(zone);
            footerZone.setText("SEC-0" + (zone + 1) + " // " + str(ZONE_TABS[zone]));
        }
        if (it.zone == 1) scrollHive(it.row, false);
        target.requestFocus();
    }

    // ---------------------------------------------------------------- moving an app

    private View moving;            // the tile being moved with the arrows, or null
    private ValueAnimator movePulse;

    /** MOVER: the tile lights up red and the arrows carry it to a new place; OK drops it, Back cancels. */
    private void startMove(App app) {
        View v = null;
        for (View f : favViews) if (((Item) f.getTag()).app == app) v = f;
        for (HexView h : hexViews) if (((Item) h.getTag()).app == app) v = h;
        if (v == null) return;
        moving = v;
        v.requestFocus();
        swapAt = -1;
        glowBehind(v);
        pulse(zoneGlow[((Item) v.getTag()).zone]);
        for (TextView h : hints) h.setText(str(R.string.move_hint));
        setStatus("移動", str(R.string.moving), str(R.string.move_pick, app.look.name.toUpperCase(Locale.ROOT)),
                str(R.string.move_drop), Kido.WARN);
        beeps.section();
        log(str(R.string.log_move, app.look.name.toUpperCase(Locale.ROOT)));
    }

    /** One step of a move: the tile takes the next place and the others slide over to make room. */
    private void moveStep(int key) {
        Item it = (Item) moving.getTag();
        boolean hive = it.zone == 1;
        List<View> seq = new ArrayList<>(hive ? hexViews : favViews);
        int i = seq.indexOf(moving), n = seq.size(), j = i;
        // Up from the first row, or Left past the first hex (the way back to MAIN when browsing), carries the app
        // up to the main panels.
        boolean up = key == KeyEvent.KEYCODE_DPAD_UP && it.row == 0, left = key == KeyEvent.KEYCODE_DPAD_LEFT && i == 0;
        if (hive && (up || left) && !favViews.isEmpty()) {
            startSwap(left);
            return;
        }
        if (key == KeyEvent.KEYCODE_DPAD_LEFT) j = i - 1;
        else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) j = i + 1;
        else if (hive) {
            float[] here = hexSlot(i);
            int row = (int) here[2] + (key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
            float best = Float.MAX_VALUE;
            for (int k = 0; k < n; k++) {
                float[] s = hexSlot(k);
                if ((int) s[2] != row) continue;
                float d = Math.abs(s[0] - here[0]);
                if (d < best) {
                    best = d;
                    j = k;
                }
            }
        }
        if (j < 0 || j >= n || j == i) return;
        seq.remove(i);
        seq.add(j, moving);
        int movedRow = 0;
        for (int k = 0; k < n; k++) {
            View v = seq.get(k);
            float x = hive ? hexSlot(k)[0] : 122 + k * 340, y = hive ? hexSlot(k)[1] : 452;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            int nx = Kido.px(x), ny = Kido.px(y);
            if (lp.leftMargin != nx || lp.topMargin != ny) {
                // Jump to the new place in the layout, then slide there from where it was on screen.
                float ox = v.getX(), oy = v.getY();
                lp.leftMargin = nx;
                lp.topMargin = ny;
                v.setLayoutParams(lp);
                v.setTranslationX(ox - nx);
                v.setTranslationY(oy - ny);
            }
            if (hive) {
                int row = (int) hexSlot(k)[2];
                v.setTag(new Item(1, ((Item) v.getTag()).app, row));
                if (v == moving) movedRow = row;
            }
        }
        if (hive) {
            hexViews.clear();
            for (View v : seq) hexViews.add((HexView) v);
            scrollHive(movedRow, true);
            hiveMoved = true;
        } else {
            favViews.clear();
            favViews.addAll(seq);
            for (View v : favViews) {
                v.animate().translationX(0).translationY(v == moving ? -Kido.px(12) : 0)
                        .setDuration(240).setInterpolator(fluid).start();
            }
        }
        glowBehind(moving);
        beeps.tick();
    }

    private int swapAt = -1;        // while moving an app up into the main panels: the panel it would replace

    /**
     * Up from the first row while moving: KIDŌ shows the main panels and lets you pick which one to swap. Up starts
     * on the panel above the app; Left comes in from the right, on the last panel, and more Left walks along.
     */
    private void startSwap(boolean fromRight) {
        App app = ((Item) moving.getTag()).app;
        int x = Math.round(moving.getX() / Math.max(1f, Kido.scale));
        swapAt = fromRight ? favViews.size() - 1 : Math.max(0, Math.min(favViews.size() - 1, Math.round((x - 122) / 340f)));
        moveTo(0);
        showSwap(app);
    }

    private void showSwap(App app) {
        View target = favViews.get(swapAt);
        App out = ((Item) target.getTag()).app;
        for (View f : favViews) {
            f.animate().translationY(f == target ? -Kido.px(12) : 0).setDuration(200).setInterpolator(fluid).start();
        }
        GlowView g = zoneGlow[0];
        hiveMoved = false;
        glowBehind(target);
        pulse(g);
        setStatus("移動", str(R.string.swap), str(R.string.swap_for, app.look.name.toUpperCase(Locale.ROOT),
                out.look.name.toUpperCase(Locale.ROOT)), str(R.string.swap_ok), Kido.WARN);
        beeps.tick();
    }

    private void swapStep(int key) {
        App app = ((Item) moving.getTag()).app;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
            // Back down into the honeycomb, still moving.
            for (View f : favViews) f.animate().translationY(0).setDuration(200).start();
            swapAt = -1;
            moveTo(1);
            glowBehind(moving);
            pulse(zoneGlow[1]);
            setStatus("移動", str(R.string.moving), str(R.string.move_pick, app.look.name.toUpperCase(Locale.ROOT)),
                    str(R.string.move_drop), Kido.WARN);
            return;
        }
        int next = swapAt + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0);
        if (next < 0 || next >= favViews.size() || next == swapAt) return;
        swapAt = next;
        showSwap(app);
    }

    /** The moved app takes the chosen main panel; the app that was there goes to the moved app's place. */
    private void commitSwap() {
        App in = ((Item) moving.getTag()).app;
        App out = ((Item) favViews.get(swapAt).getTag()).app;
        List<String> pins = shownPins();
        pins.set(swapAt, in.pkg);
        savePins(pins);
        List<String> order = new ArrayList<>();
        for (HexView h : hexViews) {
            String pkg = ((Item) h.getTag()).app.pkg;
            order.add(pkg.equals(in.pkg) ? out.pkg : pkg);
        }
        prefs.edit().putString("order", TextUtils.join(",", order)).apply();
        if (movePulse != null) movePulse.cancel();
        movePulse = null;
        moving = null;
        swapAt = -1;
        log(str(R.string.log_swap, in.look.name.toUpperCase(Locale.ROOT), out.look.name.toUpperCase(Locale.ROOT)));
        rebuild(in.pkg);
    }

    private void pulse(GlowView g) {
        if (movePulse != null) movePulse.cancel();
        for (GlowView other : zoneGlow) if (other != null && other != g) other.setAlpha(0f);
        movePulse = ValueAnimator.ofFloat(1f, 0.35f);
        movePulse.setDuration(650);
        movePulse.setRepeatMode(ValueAnimator.REVERSE);
        movePulse.setRepeatCount(ValueAnimator.INFINITE);
        movePulse.addUpdateListener(a -> g.setAlpha((float) a.getAnimatedValue()));
        movePulse.start();
    }

    /** OK keeps the new order (and renumbers the channels); Back puts everything back as it was. */
    private void finishMove(boolean keep) {
        if (moving == null) return;
        if (swapAt >= 0) {
            if (keep) {
                commitSwap();
                return;
            }
            swapAt = -1;
        }
        Item it = (Item) moving.getTag();
        if (keep) {
            if (it.zone == 0) savePins(shownPins());
            else saveOrder();
        }
        if (movePulse != null) movePulse.cancel();
        movePulse = null;
        moving = null;
        log(str(keep ? R.string.log_moved : R.string.log_unchanged, it.app.look.name.toUpperCase(Locale.ROOT)));
        rebuild(it.app.pkg);
    }

    /** The place of the k-th hex in reading order: x, y and row, in alternating rows of five and four. */
    private static float[] hexSlot(int k) {
        int row = 0, start = 0;
        while (true) {
            int per = row % 2 == 0 ? 5 : 4;
            if (k < start + per) {
                int c = k - start;
                return new float[]{150 + c * 246 + (row % 2 == 1 ? 123 : 0), 452 + row * 214, row};
            }
            start += per;
            row++;
        }
    }


    /** Apps installed, removed or updated: rebuild now if KIDŌ is on screen, otherwise when it comes back. */
    private final BroadcastReceiver packageWatch = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (resumed && menu == null && launch.getVisibility() != View.VISIBLE) rebuild(null);
            else appsChanged = true;
        }
    };

    // ---------------------------------------------------------------- readouts and log

    /** Refreshes the data block under the clock once a second, and keeps the log ticking over when idle. */
    private final Runnable dataTick = new Runnable() {
        @Override
        public void run() {
            int linked = 0;
            String on = str(R.string.linked);
            for (TextView t : inputMeta.values()) if (on.contentEquals(t.getText())) linked++;
            long up = SystemClock.elapsedRealtime() / 1000;
            updateWifi();
            String date = dateLine();
            if (!date.contentEquals(dateText.getText())) dateText.setText(date);
            dataValues.setText(String.format(Locale.ROOT, "%04d  OK\n%d MB\n%02d:%02d:%02d\n%d // %d ",
                    sysCheck, freeMb(), up / 3600, up / 60 % 60, up % 60, inputCount, linked) + str(R.string.linked_short));
            if (npPanel.getVisibility() == View.VISIBLE) {
                long t = nowPlaying.elapsedSeconds();
                if (t >= 0) npTime.showElapsed(t, nowPlaying.totalSeconds());
            }
            renderTicker();
            if (SystemClock.uptimeMillis() - lastLogAt > 6000) {
                log(str(R.string.sys_check_log, ++sysCheck, new Random().nextInt(0x10000)));
            }
            renderTicker();   // keeps the footer clock live and re-asserts the selection every second
            handler.postDelayed(this, 1000);
        }
    };

    /** Adds a line to the footer log. The newest entry is bright; the two before it trail off to the right. */
    private void log(String line) {
        lastLogAt = SystemClock.uptimeMillis();
        logLines.add(0, line);
        while (logLines.size() > 3) logLines.remove(3);
        renderTicker();
    }

    /** The footer: a live clock, the focused selection, then the latest log line — measured to fit. */
    private void renderTicker() {
        if (ticker == null) return;
        String now = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String sel = focusLabel;
        String latest = logLines.isEmpty() ? "" : logLines.get(0);
        Paint p = ticker.getPaint();
        float max = ticker.getWidth() > 0 ? ticker.getWidth() : Kido.px(860);
        String head = "   ▶ " + sel;
        String tail = latest.isEmpty() ? "" : "   //   " + latest;
        // Drop the log line before shortening the selection, so the line never runs off the view.
        if (p.measureText(now + head + tail) > max) tail = "";
        if (!sel.isEmpty() && p.measureText(now + head) > max) {
            while (sel.length() > 1 && p.measureText(now + "   ▶ " + sel + "…") > max) {
                sel = sel.substring(0, sel.length() - 1);
            }
            sel = sel.trim() + "…";
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(now);
        sb.setSpan(new ForegroundColorSpan(Kido.AMBER), 0, sb.length(), 0);
        if (!sel.isEmpty()) {
            sb.append("   ▶ ");
            int start = sb.length();
            sb.append(sel);
            sb.setSpan(new ForegroundColorSpan(Kido.INK), start, sb.length(), 0);
        }
        if (!tail.isEmpty()) {
            int start = sb.length();
            sb.append(tail);
            sb.setSpan(new ForegroundColorSpan(Kido.DIM), start, sb.length(), 0);
        }
        ticker.setText(sb);
    }

    /** Real Wi-Fi strength for the signal bars and link readouts. A wired connection shows full bars. */
    private void updateWifi() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        // Checked by transport: Android hides the Wi-Fi network id from apps without location access.
        boolean onWifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        WifiInfo info = onWifi && wm != null ? wm.getConnectionInfo() : null;
        String quality;
        if (info != null && info.getRssi() > -127) {
            wifiLevel = WifiManager.calculateSignalLevel(info.getRssi(), 21) / 20f;
            wifiRate = info.getLinkSpeed() + " MBPS // " + info.getRssi() + " DBM";
            quality = str(wifiLevel > 0.7f ? R.string.wifi_strong : wifiLevel > 0.45f ? R.string.wifi_good
                    : wifiLevel > 0.25f ? R.string.wifi_fair : R.string.wifi_weak);
        } else if (caps != null) {
            wifiLevel = 1f;
            wifiRate = str(R.string.wired_ok);
            quality = str(R.string.wired);
        } else {
            wifiLevel = 0f;
            wifiRate = str(R.string.no_link);
            quality = str(R.string.offline);
        }
        readLink.setText(quality);
        readLink.setTextColor(wifiLevel > 0.45f ? Kido.GREEN : wifiLevel > 0.25f ? Kido.AMBER : Kido.WARN);
        readPills.setLevel(wifiLevel);
        detailPills.setLevel(wifiLevel);
        detailRate.setText(wifiRate);
    }

    /** When an app was last updated, e.g. 12 OCT, with the year added if it isn't this year. */
    private String updatedOn(String pkg) {
        try {
            long t = getPackageManager().getPackageInfo(pkg, 0).lastUpdateTime;
            boolean thisYear = new SimpleDateFormat("yyyy", Locale.US).format(new Date(t))
                    .equals(new SimpleDateFormat("yyyy", Locale.US).format(new Date()));
            return dateText(thisYear ? "dd MMM" : "dd MMM yy", t);
        } catch (PackageManager.NameNotFoundException e) {
            return "--";
        }
    }

    private long freeMb() {
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(info);
        return info.availMem / (1024 * 1024);
    }

    // ---------------------------------------------------------------- the Input button helper

    /** True if an entry in the enabled accessibility services (full or short form) is KIDŌ's own helper. */
    private boolean isInputService(String entry) {
        return new ComponentName(this, InputKeyService.class).equals(ComponentName.unflattenFromString(entry));
    }

    private boolean inputKeyOn() {
        String list = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list != null) for (String s : list.split(":")) if (isInputService(s)) return true;
        return false;
    }

    /**
     * Switches the Input button helper on or off. With it on, Input opens the inputs panel from any app, but
     * Android stops repeating a held volume key (it steps once per press); with it off, volume is continuous.
     * Needs WRITE_SECURE_SETTINGS, granted once over ADB.
     */
    private void toggleInputKey() {
        boolean on = !inputKeyOn();
        try {
            android.content.ContentResolver cr = getContentResolver();
            String list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            List<String> items = new ArrayList<>();
            // Other services the user has on are kept exactly as they are.
            if (list != null) for (String s : list.split(":")) if (!s.isEmpty() && !isInputService(s)) items.add(s);
            if (on) items.add(new ComponentName(this, InputKeyService.class).flattenToString());
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, TextUtils.join(":", items));
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, items.isEmpty() ? 0 : 1);
            flashToast("入力", str(on ? R.string.input_on_toast : R.string.input_off_toast));
            log(str(on ? R.string.log_input_on : R.string.log_input_off));
        } catch (SecurityException e) {
            flashToast("入力", str(R.string.input_no_permission));
        }
    }

    /**
     * NOW PLAYING on or off. It needs notification access, which Android only lets the user give: KIDŌ opens
     * the TV's notification access screen if it has one, and shows the adb command either way (many TVs hide
     * that screen). Turning it off stops reading at once; taking the access back is the adb command it shows.
     */
    private void toggleNowPlaying() {
        boolean on = !prefs.getBoolean("nowplaying", false);
        prefs.edit().putBoolean("nowplaying", on).apply();
        String component = NowPlaying.listener(this).flattenToShortString();
        log(str(on ? R.string.log_np_on : R.string.log_np_off));
        if (!on) {
            nowPlaying.stop();
            flashToast("音楽", str(R.string.np_off_toast, component));
            return;
        }
        if (nowPlaying.start()) {
            flashToast("音楽", str(R.string.np_on_toast));
            return;
        }
        flashToast("音楽", str(R.string.np_needs_access, component));
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            // No such screen on this TV: the adb command in the strip is the way.
        }
    }

    private void toggleSound() {
        boolean on = !beeps.isOn();
        beeps.setOn(on);
        prefs.edit().putBoolean("sound", on).apply();
        beeps.tick();
        flashToast("音響", str(on ? R.string.sound_on_toast : R.string.sound_off_toast));
        log(str(on ? R.string.log_sound_on : R.string.log_sound_off));
    }

    // ---------------------------------------------------------------- input alert

    private final TvInputManager.TvInputCallback inputWatch = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputStateChanged(String inputId, int state) {
            TextView meta = inputMeta.get(inputId);
            if (meta == null) {
                refreshSoon();      // a CEC device on a port changed: its name may have changed too
                return;
            }
            boolean linked = state == TvInputManager.INPUT_STATE_CONNECTED;
            refreshDevices();
            if (linked && resumed) showAlert(inputId);
        }

        @Override
        public void onInputAdded(String inputId) {
            // A console that turns on announces itself over HDMI-CEC as a new input under its port.
            TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
            TvInputInfo info = tim != null ? tim.getTvInputInfo(inputId) : null;
            String port = info != null ? info.getParentId() : null;
            boolean isNew = port != null && inputMeta.containsKey(port) && cecSeen.get(port) == null;
            refreshDevices();
            if (isNew && cecSeen.get(port) != null && resumed) showAlert(port);
        }

        @Override
        public void onInputRemoved(String inputId) {
            refreshSoon();
        }

        @Override
        public void onInputUpdated(String inputId) {
            refreshSoon();
        }

        @Override
        public void onTvInputInfoUpdated(TvInputInfo info) {
            refreshSoon();
        }
    };

    private final Runnable refreshDevicesRun = this::refreshDevices;

    /** CEC devices often announce themselves in a burst; wait for it to settle before relabeling. */
    private void refreshSoon() {
        handler.removeCallbacks(refreshDevicesRun);
        handler.postDelayed(refreshDevicesRun, 400);
    }

    /** Relabels every HDMI box with the device now on that port, or the port's own name when there is none. */
    private void refreshDevices() {
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim == null) return;
        for (Map.Entry<String, TextView> e : inputNameViews.entrySet()) {
            String id = e.getKey();
            String port = inputPortLabel.get(id);
            String dev = deviceOn(tim, id);
            String shown = dev != null ? dev : port;
            if (!shown.contentEquals(e.getValue().getText())) {
                e.getValue().setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Kido.px(30));
                e.getValue().setText(shown);
                fitLine(e.getValue(), inputNameWidth > 0 ? inputNameWidth : Kido.px(146));
            }
            String left = dev != null ? port : str(R.string.port_n, inputPortNo.get(id));
            TextView ml = inputPortViews.get(id);
            if (ml != null) ml.setText(left);
            String cec = cecDeviceOn(tim, id);
            cecSeen.put(id, cec);
            boolean linked = tim.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED || cec != null;
            String state = str(linked ? R.string.linked : R.string.empty);
            TextView meta = inputMeta.get(id);
            if (meta != null && !state.contentEquals(meta.getText())) meta.setText(state);
            String[] st = inputStatus.get(id);
            if (st != null) {
                st[2] = shown + " // " + left;
                st[3] = state;
            }
            inputLabels.put(id, shown);
        }
        if (alertInput != null && alert != null && alert.getVisibility() == View.VISIBLE) {
            alertDetail.setText(str(R.string.signal_locked, inputLabels.get(alertInput)));
        }
    }

    /**
     * The name of what is plugged into an HDMI port: the name an HDMI-CEC device announces (for example
     * "PlayStation 5"), or failing that the name given to the port in the TV's input settings. Null when
     * neither is known, so the box keeps showing the port.
     */
    private String deviceOn(TvInputManager tim, String portId) {
        if (tim == null || portId == null) return null;
        String cec = cecDeviceOn(tim, portId);
        if (cec != null) return cec;
        TvInputInfo self = tim.getTvInputInfo(portId);
        return self != null ? nameOf(self, false) : null;
    }

    /** The name an HDMI-CEC device on this port announces, or null when the TV lists none under it. */
    private String cecDeviceOn(TvInputManager tim, String portId) {
        if (tim == null || portId == null) return null;
        for (TvInputInfo info : tim.getTvInputList()) {
            if (!portId.equals(info.getParentId())) continue;
            String name = nameOf(info, true);
            if (name != null) return name;
        }
        return null;
    }

    private String nameOf(TvInputInfo info, boolean orLabel) {
        CharSequence custom = info.loadCustomLabel(this);
        if (custom != null && custom.toString().trim().length() > 0) return custom.toString().trim().toUpperCase(Locale.ROOT);
        if (!orLabel) return null;
        CharSequence label = info.loadLabel(this);
        return label != null && label.toString().trim().length() > 0 ? label.toString().trim().toUpperCase(Locale.ROOT) : null;
    }

    /** The panel that drops in when something is plugged into an HDMI port. OK switches to it. */
    private void buildAlert() {
        alert = new FrameLayout(this);
        alert.setBackground(box(0xFF050403, Kido.WARN, 3));
        alert.setVisibility(View.GONE);
        FrameLayout pulse = new FrameLayout(this);
        place(pulse, new Stripes(this, Kido.WARN), 0, 0, 1240, 26);
        place(pulse, new Stripes(this, Kido.WARN), 0, 254, 1240, 26);
        TextView k = text("入力検知", Kido.mincho, 110, Kido.WARN, 0);
        k.setTextScaleX(0.8f);
        k.setShadowLayer(Kido.px(24), 0, 0, Kido.withAlpha(Kido.WARN, 0.8f));
        place(pulse, k, 40, 74, -1, -1);
        place(pulse, text(str(R.string.input_detected), Kido.condBold, 52, Kido.WARN, 0.14f), 470, 62, -1, -1);
        alert.addView(pulse, match());
        alertDetail = text("", Kido.mono, 28, Kido.CREAM, 0.04f);
        place(alert, alertDetail, 474, 134, 740, -1);
        place(alert, text(str(R.string.alert_keys), Kido.mono, 22, Kido.DIM, 0.06f), 474, 192, -1, -1);
        place(root, alert, 340, 400, 1240, 280);
        unclip(k);
        // A slow pulse, well under three flashes a second.
        alertPulse = ValueAnimator.ofFloat(1f, 0.45f);
        alertPulse.setDuration(700);
        alertPulse.setRepeatMode(ValueAnimator.REVERSE);
        alertPulse.setRepeatCount(ValueAnimator.INFINITE);
        alertPulse.addUpdateListener(a -> pulse.setAlpha((float) a.getAnimatedValue()));
    }

    private void showAlert(String inputId) {
        alertInput = inputId;
        String label = inputLabels.get(inputId);
        alertDetail.setText(str(R.string.signal_locked, label));
        alert.animate().cancel();
        alert.setVisibility(View.VISIBLE);
        alert.setAlpha(0f);
        alert.setTranslationY(-Kido.px(40));
        alert.animate().alpha(1f).translationY(0).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
        alertPulse.start();
        beeps.alert();
        log(str(R.string.log_alert, label));
        handler.removeCallbacks(hideAlert);
        handler.postDelayed(hideAlert, 8000);
    }

    private final Runnable hideAlert = () -> {
        handler.removeCallbacks(this.hideAlert);
        if (alert.getVisibility() != View.VISIBLE) return;
        alert.animate().cancel();
        alert.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            alert.setVisibility(View.GONE);
            alertPulse.cancel();
        }).start();
    };

    // ---------------------------------------------------------------- boot check

    /** Runs the system check once per TV boot, the first time KIDŌ comes up. */
    private void maybeBoot() {
        int count = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (count == -1 || count == prefs.getInt("boot", -2)) return;
        prefs.edit().putInt("boot", count).apply();
        showBoot();
    }

    /** A short system check: lines come up one by one, a bar fills, then it fades to the home screen. Any key skips it. */
    private void showBoot() {
        FrameLayout b = new FrameLayout(this);
        b.setBackgroundColor(Kido.VOID);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = row();
        head.setGravity(Gravity.BOTTOM);
        TextView k = text("起動確認", Kido.mincho, 120, 0xFFFFFFFF, 0);
        k.setTextScaleX(0.8f);
        k.setShadowLayer(Kido.px(24), 0, 0, Kido.withAlpha(Kido.ORANGE, 0.6f));
        head.addView(k);
        head.addView(gap(30));
        LinearLayout hs = new LinearLayout(this);
        hs.setOrientation(LinearLayout.VERTICAL);
        hs.setPadding(0, 0, 0, Kido.px(18));
        hs.addView(text(str(R.string.system_check), Kido.condBold, 44, Kido.AMBER, 0.16f));
        hs.addView(text("KIDŌ v" + versionName(), Kido.mono, 24, Kido.DIM, 0.06f));
        head.addView(hs);
        col.addView(head);
        col.addView(glowRule(Kido.AMBER));

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        String approved = str(R.string.approved);
        String[][] checks = {
                {str(R.string.subsystem, 1), approved},
                {str(R.string.subsystem, 2), approved},
                {str(R.string.subsystem, 3), approved},
                {str(R.string.check_display, dm.widthPixels, dm.heightPixels), "OK"},
                {str(R.string.check_inputs, inputCount), "OK"},
                {str(R.string.check_channels, channelCount), "OK"},
                {str(R.string.check_memory, freeMb()), "OK"}};
        List<View> steps = new ArrayList<>();
        for (String[] c : checks) {
            LinearLayout r = row();
            r.addView(text(c[0], Kido.mono, 30, Kido.INK, 0.04f), new LinearLayout.LayoutParams(Kido.px(820), -2));
            r.addView(text(c[1], Kido.mono, 30, Kido.GREEN, 0.04f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Kido.px(14);
            r.setAlpha(0f);
            col.addView(r, lp);
            steps.add(r);
        }
        TextView done = text("全系統 正常   " + str(R.string.all_nominal), Kido.condBold, 44, Kido.GREEN, 0.12f);
        done.setShadowLayer(Kido.px(18), 0, 0, Kido.withAlpha(Kido.GREEN, 0.55f));
        done.setAlpha(0f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2);
        dlp.topMargin = Kido.px(30);
        col.addView(done, dlp);
        steps.add(done);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(box(0, Kido.LINE, 2));
        View fill = new View(this);
        fill.setBackgroundColor(Kido.GREEN);
        fill.setPivotX(0);
        fill.setScaleX(0f);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-1, -1);
        flp.setMargins(Kido.px(5), Kido.px(5), Kido.px(5), Kido.px(5));
        track.addView(fill, flp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, Kido.px(28));
        tlp.topMargin = Kido.px(24);
        col.addView(track, tlp);
        TextView build = text(str(R.string.build_credit), Kido.mono, 20, Kido.DIM, 0.12f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.topMargin = Kido.px(22);
        col.addView(build, blp);
        b.addView(col, new FrameLayout.LayoutParams(Kido.px(1300), -2, Gravity.CENTER));
        root.addView(b, root.indexOfChild(scan), match());
        unclip(k);
        boot = b;

        for (int i = 0; i < steps.size(); i++) {
            View s = steps.get(i);
            b.postDelayed(() -> s.animate().alpha(1f).setDuration(120).start(), 300L + i * 170L);
        }
        long filled = 300L + steps.size() * 170L;
        b.postDelayed(() -> fill.animate().scaleX(1f).setDuration(450).setInterpolator(snap).start(), filled);
        b.postDelayed(() -> {
            if (boot == b) beeps.boot();
        }, filled + 450);
        b.postDelayed(this::endBoot, filled + 1000);
    }

    private void endBoot() {
        if (boot == null) return;
        FrameLayout b = boot;
        boot = null;
        b.animate().alpha(0f).setDuration(400).withEndAction(() -> root.removeView(b)).start();
        intro(zone);
        log(str(R.string.log_boot));
    }

    // ---------------------------------------------------------------- small helpers

    /** A string from resources, filled in with Locale.ROOT so numbers always come out as plain digits. */
    private String str(int id, Object... args) {
        String s = getString(id);
        return args.length == 0 ? s : String.format(Locale.ROOT, s, args);
    }

    private TextView text(String s, Typeface tf, float size, int color, float spacing) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTypeface(tf);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Kido.px(size));
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (spacing != 0) t.setLetterSpacing(spacing);
        return t;
    }

    /** Shrinks a single-line label until it fits the width, for long device names on narrow input boxes. */
    private static void fitLine(TextView t, int width) {
        if (width <= 0) return;
        float size = t.getTextSize();
        Paint p = new Paint(t.getPaint());
        p.setTextSize(size);
        float w = p.measureText(t.getText().toString());
        if (w > width) t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * width / w * 0.98f);
    }

    /** Shrinks the text until its longest word fits on one line, so names never break mid-word. */
    private static void fitWords(TextView t, int width) {
        Paint p = new Paint(t.getPaint());
        float size = t.getTextSize();
        for (String word : t.getText().toString().split(" ")) {
            p.setTextSize(size);
            float w = p.measureText(word);
            if (w > width) size = size * width / w;
        }
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
    }

    /** Lets a glowing view draw its shadow past its own edges by turning off clipping in every parent above it. */
    private static void unclip(View v) {
        for (android.view.ViewParent p = v.getParent(); p instanceof ViewGroup; p = p.getParent()) {
            ((ViewGroup) p).setClipChildren(false);
        }
    }

    private String dateLine() {
        return dateText("EEE dd MMM yyyy", System.currentTimeMillis()) + "  //  " + str(R.string.system_nominal);
    }

    /** A date in the interface's language, in capitals and without abbreviation dots (MIÉ 21 OCT, not mié. 21 oct.). */
    private String dateText(String pattern, long time) {
        Locale l = Kido.dateLocale(this);
        return new SimpleDateFormat(pattern, l).format(new Date(time)).replace(".", "").toUpperCase(l);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private View gap(float w) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(Kido.px(w), 1));
        return v;
    }

    /** A 6px rule in the app's color with a soft glow; negative margins keep the spacing of a plain rule. */
    private View glowRule(int color) {
        GlowView g = new GlowView(this, Kido.px(14), false);
        g.setColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Kido.px(34));
        lp.topMargin = -Kido.px(14);
        lp.bottomMargin = -Kido.px(14);
        g.setLayoutParams(lp);
        return g;
    }

    private static GradientDrawable box(int fill, int stroke, float strokeWidth) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        if (stroke != 0) d.setStroke(Kido.px(strokeWidth), stroke);
        return d;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    /** Places a child on the 1920x1080 grid; a negative width or height means wrap content. */
    private static void place(ViewGroup parent, View v, float x, float y, float w, float h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                w < 0 ? -2 : Kido.px(w), h < 0 ? -2 : Kido.px(h));
        lp.leftMargin = Kido.px(x);
        lp.topMargin = Kido.px(y);
        parent.addView(v, lp);
    }

    private static String randomBits(int n) {
        StringBuilder b = new StringBuilder();
        Random r = new Random();
        for (int i = 0; i < n; i++) b.append(r.nextBoolean() ? '1' : '0');
        return b.toString();
    }

    /** A small play or pause mark, drawn rather than typed so it doesn't depend on a font having the symbol. */
    static final class PlayGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean playing;

        PlayGlyph(Context c) {
            super(c);
        }

        void set(boolean playing, int color) {
            this.playing = playing;
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (playing) {
                path.reset();
                path.moveTo(0, 0);
                path.lineTo(w, h / 2);
                path.lineTo(0, h);
                path.close();
                c.drawPath(path, paint);
            } else {
                c.drawRect(0, 0, w * 0.36f, h, paint);
                c.drawRect(w * 0.64f, 0, w, h, paint);
            }
        }
    }

    /** Diagonal hazard stripes. */
    static final class Stripes extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Stripes(Context c, int color) {
            super(c);
            paint.setColor(color);
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), step = Kido.px(44), band = Kido.px(22);
            path.reset();
            for (float x = -h; x < getWidth() + h; x += step) {
                path.moveTo(x, h);
                path.lineTo(x + h, 0);
                path.lineTo(x + h + band, 0);
                path.lineTo(x + band, h);
                path.close();
            }
            c.drawPath(path, paint);
        }
    }
}
