package dev.myvu.sample;

import android.Manifest;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import dev.myvu.sdk.ConnectionState;
import dev.myvu.sdk.MyvuClient;
import dev.myvu.sdk.protocol.link.DeviceInfo;
import dev.myvu.sdk.util.SdkLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One screen to run the glasses: connect, put your own words on the lens, live
 * captions, and a few quick tests. Built in code to keep the sample
 * self-contained. {@link MyvuService} owns the connection.
 */
public class MainActivity extends AppCompatActivity
        implements LogRingBuffer.Listener, CaptionController.Listener {

    private static final LogRingBuffer LOG = new LogRingBuffer();

    static {
        SdkLog.setLogger(LOG);
    }

    private static final int BG = 0xFF0F1418;
    private static final int CARD = 0xFF1A2127;
    private static final int FIELD = 0xFF0F1418;
    private static final int OUTLINE = 0xFF3A4852;
    private static final int TEXT = 0xFFF1F4F6;
    private static final int MUTED = 0xFFAEBAC2;
    private static final int ACCENT = 0xFF57D3C0;
    private static final int ON_ACCENT = 0xFF06201C;
    private static final int GREEN = 0xFF6FD69B;
    private static final int AMBER = 0xFFFFC857;
    private static final int GREY = 0xFF7E8B94;

    private static final int REQUEST_CONNECT = 1;
    private static final int REQUEST_MIC = 2;
    private static final int LOG_LINES_SHOWN = 80;

    // Prompter documents are keyed by title.
    private static final String TITLE_WORDS = "Words";
    private static final String TITLE_DEMO = "Demo";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private CaptionController captions;
    private CaptionDisplay lens;
    /** Set once the user agrees to the standard speech service; forgotten on restart. */
    private boolean standardSpeechAllowed;
    private ConnectionState shownState;
    private String pendingMac;

    private View statusDot;
    private TextView statusText;
    private TextView statusHint;
    private Button connectButton;
    private EditText wordsBox;
    private Button captionButton;
    private TextView captionStatus;
    private TextView captionText;
    private Button cardsButton;
    private Button streamButton;
    private Button musicButton;
    private EditText senderBox;
    private LinearLayout details;
    private Button detailsButton;
    private EditText macBox;
    private TextView logView;
    private final List<View> needGlasses = new ArrayList<>();

    /** Polled, because the service creates its client a moment after we ask it to. */
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 500);
        }
    };
    private final Runnable logTick = new Runnable() {
        @Override
        public void run() {
            renderLog();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(MyvuService.PREFS, MODE_PRIVATE);
        captions = new CaptionController(this, this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        setContentView(buildUi());
    }

    @Override
    protected void onStart() {
        super.onStart();
        LOG.addListener(this);
        shownState = null;
        statusTick.run();
        renderLog();
    }

    @Override
    protected void onStop() {
        // Never listen while the app is out of sight.
        captions.stop("Captions stopped because you left the app.");
        prefs.edit().putString("words", wordsBox.getText().toString())
                .putString("sender", sender()).apply();
        handler.removeCallbacks(statusTick);
        handler.removeCallbacks(logTick);
        LOG.removeListener(this);
        super.onStop();
    }

    // -------------------------------------------------------------- status

    private static MyvuClient client() {
        return MyvuService.client();
    }

    private static ConnectionState state() {
        MyvuClient c = client();
        return c == null ? ConnectionState.IDLE : c.state();
    }

    private void refreshStatus() {
        ConnectionState s = state();
        if (s == shownState) return;
        boolean justConnected = s == ConnectionState.READY && shownState != null;
        shownState = s;

        String title;
        String hint;
        int color;
        String button;
        switch (s) {
            case READY:
                title = "Connected";
                hint = describeGlasses();
                color = GREEN;
                button = "Disconnect";
                break;
            case CONNECTING:
                title = "Looking for your glasses";
                hint = "Keep them awake and close to this phone.";
                color = AMBER;
                button = "Stop";
                break;
            case BONDING:
            case PAIRING:
            case SESSION:
                title = "Found them, connecting";
                hint = "This takes a few seconds.";
                color = AMBER;
                button = "Stop";
                break;
            case FAILED:
                title = "Couldn't connect";
                hint = "Wake the glasses with the button on the right arm, then tap Connect.";
                color = GREY;
                button = "Connect my glasses";
                break;
            default:
                title = "Not connected";
                hint = "Wake the glasses with the button on the right arm, then tap Connect.";
                color = GREY;
                button = "Connect my glasses";
                break;
        }
        statusText.setText(title);
        statusHint.setText(hint);
        ((GradientDrawable) statusDot.getBackground()).setColor(color);
        connectButton.setText(button);
        for (View v : needGlasses) v.setAlpha(s == ConnectionState.READY ? 1f : 0.45f);

        // Whatever was on the lens went away with the link.
        if (justConnected && captions.isRunning()) lens.show(captions.currentText());
    }

    private static String describeGlasses() {
        MyvuClient c = client();
        DeviceInfo info = c == null ? null : c.glassesInfo();
        if (info == null || info.name == null || info.name.isEmpty()) return "Your glasses are ready.";
        return info.battery > 0
                ? info.name + ", battery " + info.battery + "% when it connected"
                : info.name;
    }

    // -------------------------------------------------------------- actions

    private void onConnectButton() {
        ConnectionState s = state();
        if (s == ConnectionState.IDLE || s == ConnectionState.FAILED) {
            connect(null);
        } else {
            MyvuService.stop(this);
        }
    }

    /** @param mac the glasses' address, or null to search for them */
    private void connect(String mac) {
        pendingMac = mac;
        List<String> missing = missingPermissions();
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQUEST_CONNECT);
            return;
        }
        MyvuService.start(this, mac);
    }

    private void connectToTypedAddress() {
        String mac = macBox.getText().toString().trim().toUpperCase(Locale.US);
        if (!BluetoothAdapter.checkBluetoothAddress(mac)) {
            toast("That is not a full address, like AA:BB:CC:DD:EE:FF");
            return;
        }
        prefs.edit().putString(MyvuService.PREF_MAC, mac).apply();
        connect(mac);
    }

    private void showMyWords() {
        final String words = wordsBox.getText().toString().trim();
        if (words.isEmpty()) {
            toast("Type or paste something first");
            return;
        }
        hideKeyboard();
        captions.stop("Captions are off.");
        withGlasses(new GlassesAction() {
            @Override
            public void run(MyvuClient c) {
                c.openTeleprompter(words, TITLE_WORDS);
                toast("Sent. Look through the lens.");
            }
        });
    }

    private interface GlassesAction {
        void run(MyvuClient c);
    }

    private void withGlasses(GlassesAction action) {
        MyvuClient c = client();
        if (c == null || c.state() != ConnectionState.READY) {
            toast("Connect your glasses first");
            return;
        }
        action.run(c);
    }

    // ------------------------------------------------------------- captions

    private void onCaptionButton() {
        if (captions.isRunning()) {
            captions.stop("Captions are off.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC);
            return;
        }
        if (CaptionController.canStayOnPhone(this)) {
            startCaptions(true);
        } else if (!CaptionController.isAvailable(this)) {
            captionStatus.setText("This phone has no speech recognition turned on.");
        } else if (standardSpeechAllowed) {
            startCaptions(false);
        } else {
            askAboutStandardSpeech();
        }
    }

    private void askAboutStandardSpeech() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Use the standard speech service?")
                .setMessage("This phone doesn't offer on-phone speech recognition to this app. "
                        + "The standard service also works, but it may send your voice to the "
                        + "company that makes it (often Google) to turn it into text.")
                .setPositiveButton("Use it", (dialog, which) -> {
                    standardSpeechAllowed = true;
                    startCaptions(false);
                })
                .setNegativeButton("No thanks", null)
                .show();
    }

    private void startCaptions(boolean stayOnPhone) {
        hideKeyboard();
        captionText.setVisibility(View.GONE);
        captionStatus.setText("Starting...");
        lens = newDisplay();
        captions.start(stayOnPhone);
        if (!captions.isRunning()) return;
        captionButton.setText("Stop captions");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        lens.show(captions.currentText());
        if (state() != ConnectionState.READY) {
            toast("No glasses connected, so captions show here only");
        }
    }

    private CaptionDisplay newDisplay() {
        return prefs.getBoolean("stream", false)
                ? new CaptionDisplay.Stream() : new CaptionDisplay.Cards();
    }

    /** Can be changed while captions run, to compare the two. */
    private void chooseStyle(boolean stream) {
        if (prefs.getBoolean("stream", false) == stream) return;
        prefs.edit().putBoolean("stream", stream).apply();
        paintStyle();
        if (!captions.isRunning()) return;
        lens.close("Switching...");
        lens = newDisplay();
        lens.show(captions.currentText());
    }

    private void paintStyle() {
        boolean stream = prefs.getBoolean("stream", false);
        cardsButton.setText(stream ? "Cards" : "\u2713 Cards");
        streamButton.setText(stream ? "\u2713 Smooth" : "Smooth");
        cardsButton.setTextColor(stream ? MUTED : ACCENT);
        streamButton.setTextColor(stream ? ACCENT : MUTED);
    }

    private void toggleMusicTouch() {
        boolean on = !prefs.getBoolean(MyvuService.PREF_MUSIC_TOUCH, false);
        prefs.edit().putBoolean(MyvuService.PREF_MUSIC_TOUCH, on).apply();
        paintMusicTouch();
        MyvuClient c = client();
        if (c != null && c.state() == ConnectionState.READY) c.setMusicTpControl(on);
    }

    private void paintMusicTouch() {
        musicButton.setText(prefs.getBoolean(MyvuService.PREF_MUSIC_TOUCH, false)
                ? "Music taps: on" : "Music taps: off");
    }

    /** The name on notifications the glasses show. */
    private String sender() {
        String name = senderBox.getText().toString().trim();
        return name.isEmpty() ? "Scout" : name;
    }

    @Override
    public void onCaptionStatus(String status) {
        captionStatus.setText(status);
    }

    @Override
    public void onCaptionText(String text) {
        captionText.setText(text);
        captionText.setVisibility(View.VISIBLE);
        lens.show(text);
    }

    @Override
    public void onCaptionsStopped(String why) {
        captionStatus.setText(why);
        captionButton.setText("Start captions");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        lens.close("Captions are off.");
    }

    // ---------------------------------------------------------- permissions

    private List<String> missingPermissions() {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            addIfMissing(missing, Manifest.permission.BLUETOOTH_CONNECT);
            addIfMissing(missing, Manifest.permission.BLUETOOTH_SCAN);
        }
        // Optional: only shows the "connected" notice. Asked once, never insisted on.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !prefs.getBoolean("asked_notifications", false)) {
            addIfMissing(missing, Manifest.permission.POST_NOTIFICATIONS);
            prefs.edit().putBoolean("asked_notifications", true).apply();
        }
        return missing;
    }

    private void addIfMissing(List<String> out, String permission) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            out.add(permission);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CONNECT) {
            boolean bluetoothOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || (granted(Manifest.permission.BLUETOOTH_CONNECT)
                    && granted(Manifest.permission.BLUETOOTH_SCAN));
            if (bluetoothOk) {
                MyvuService.start(this, pendingMac);
            } else {
                toast("The app needs the Nearby devices permission to find your glasses");
            }
        } else if (requestCode == REQUEST_MIC) {
            if (granted(Manifest.permission.RECORD_AUDIO)) {
                onCaptionButton();
            } else {
                captionStatus.setText("Captions need the microphone permission.");
            }
        }
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------ log

    @Override
    public void onLine(String line) {
        // Bursts of lines are drawn together.
        handler.removeCallbacks(logTick);
        handler.postDelayed(logTick, 200);
    }

    private void renderLog() {
        if (details.getVisibility() != View.VISIBLE) return;
        List<String> lines = LOG.history();
        int from = Math.max(0, lines.size() - LOG_LINES_SHOWN);
        logView.setText(join(lines.subList(from, lines.size())));
    }

    private void copyLog() {
        String text = "MYVU Sample " + BuildConfig.VERSION_NAME + ", " + Build.MANUFACTURER + " "
                + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n"
                + join(LOG.history());
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("MYVU log", text));
        toast("Copied. Paste it wherever you need it.");
    }

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }

    // ------------------------------------------------------------------- UI

    private View buildUi() {
        LinearLayout page = column();
        int pad = dp(16);
        page.setPadding(pad, pad, pad, dp(32));

        // Status and connect
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        statusDot.setBackground(shape(GREY, 7, 0));
        LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(dp(14), dp(14));
        dot.rightMargin = dp(10);
        statusRow.addView(statusDot, dot);
        statusText = label("Not connected", 22, TEXT);
        statusText.setTypeface(Typeface.DEFAULT_BOLD);
        statusRow.addView(statusText);
        page.addView(statusRow);
        statusHint = label("", 16, MUTED);
        page.addView(statusHint, spaced(4));
        connectButton = button("Connect my glasses", true, v -> onConnectButton());
        page.addView(connectButton, spaced(12));

        // Your own words
        LinearLayout words = card("Your words on the lens");
        wordsBox = field("Type or paste anything here");
        wordsBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        wordsBox.setMinLines(3);
        wordsBox.setMaxLines(8);
        wordsBox.setGravity(Gravity.TOP | Gravity.START);
        wordsBox.setText(prefs.getString("words", ""));
        // Let a long text scroll inside the box instead of moving the whole page.
        wordsBox.setOnTouchListener((v, e) -> {
            if (v.canScrollVertically(1) || v.canScrollVertically(-1)) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        words.addView(wordsBox, spaced(10));
        words.addView(needsGlasses(button("Show on my glasses", true, v -> showMyWords())),
                spaced(10));
        page.addView(words, spaced(16));

        // Live captions
        LinearLayout cap = card("Live captions");
        cap.addView(label("This phone listens and shows what it hears on the lens. "
                + "It only listens while this screen is open. "
                + "Let people know when you use it.", 16, MUTED), spaced(4));
        captionButton = button("Start captions", true, v -> onCaptionButton());
        cap.addView(captionButton, spaced(10));
        cardsButton = button("Cards", false, v -> chooseStyle(false));
        streamButton = button("Smooth", false, v -> chooseStyle(true));
        cap.addView(row(cardsButton, streamButton), spaced(8));
        cap.addView(label("Cards: a fresh card every 2 seconds. "
                + "Smooth: words flow in, but it's experimental.", 14, MUTED), spaced(4));
        paintStyle();
        captionStatus = label("Captions are off.", 16, MUTED);
        cap.addView(captionStatus, spaced(8));
        captionText = label("", 18, TEXT);
        captionText.setVisibility(View.GONE);
        cap.addView(captionText, spaced(4));
        page.addView(cap, spaced(16));

        // Quick tests
        LinearLayout tests = card("Quick tests");
        tests.addView(label("Close the prompter on the glasses before you test a notification. "
                + "It blocks them while it is open.", 16, MUTED), spaced(4));
        tests.addView(row(
                test("Notification", c -> c.showNotification(
                        "Test", "Hello from your phone", sender())),
                test("Demo text", c -> c.openTeleprompter(
                        "This is a test.\nThe text on your glasses came from your phone.",
                        TITLE_DEMO))), spaced(10));
        tests.addView(row(
                test("Brightness low", c -> c.setBrightness(2)),
                test("Brightness max", c -> c.setBrightness(10))), spaced(8));
        tests.addView(row(
                test("Sync time", MyvuClient::syncTime),
                test("Trackpad click", MyvuClient::trackpadClick)), spaced(8));
        musicButton = button("", false, v -> toggleMusicTouch());
        paintMusicTouch();
        tests.addView(musicButton, spaced(8));
        tests.addView(label("Off: taps on the glasses no longer ask for music.", 14, MUTED),
                spaced(4));
        page.addView(tests, spaced(16));

        // Details, for fixing problems
        detailsButton = button("Show details", false, v -> toggleDetails());
        page.addView(detailsButton, spaced(16));
        details = card("Details");
        details.setVisibility(View.GONE);
        details.addView(label("Name on notifications:", 16, MUTED), spaced(4));
        senderBox = field("Scout");
        senderBox.setSingleLine(true);
        senderBox.setText(prefs.getString("sender", "Scout"));
        details.addView(senderBox, spaced(8));
        details.addView(label("Only needed if the search can't find your glasses:", 16, MUTED),
                spaced(14));
        macBox = field("Like AA:BB:CC:DD:EE:FF");
        macBox.setSingleLine(true);
        macBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        macBox.setText(prefs.getString(MyvuService.PREF_MAC, ""));
        details.addView(macBox, spaced(8));
        details.addView(button("Connect to this address", false, v -> connectToTypedAddress()),
                spaced(8));
        details.addView(button("Copy log", false, v -> copyLog()), spaced(8));
        logView = label("", 12, MUTED);
        logView.setTypeface(Typeface.MONOSPACE);
        details.addView(logView, spaced(10));
        page.addView(details, spaced(8));

        TextView version = label("MYVU Sample " + BuildConfig.VERSION_NAME
                + ". No internet permission.", 14, GREY);
        page.addView(version, spaced(16));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.addView(page);
        // Otherwise the text box grabs focus and opens the keyboard at launch.
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        return scroll;
    }

    private void toggleDetails() {
        boolean show = details.getVisibility() != View.VISIBLE;
        details.setVisibility(show ? View.VISIBLE : View.GONE);
        detailsButton.setText(show ? "Hide details" : "Show details");
        if (show) {
            String saved = prefs.getString(MyvuService.PREF_MAC, "");
            if (macBox.getText().length() == 0) macBox.setText(saved);
            renderLog();
        }
    }

    private Button test(String text, GlassesAction action) {
        Button b = button(text, false, v -> withGlasses(action));
        needsGlasses(b);
        return b;
    }

    private View needsGlasses(View v) {
        needGlasses.add(v);
        return v;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout card(String title) {
        LinearLayout c = column();
        c.setBackground(shape(CARD, 16, 0));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        TextView t = label(title, 19, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);
        return c;
    }

    private LinearLayout row(View left, View right) {
        LinearLayout r = new LinearLayout(this);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        LinearLayout.LayoutParams rr = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rr.leftMargin = dp(8);
        r.addView(left, l);
        r.addView(right, rr);
        return r;
    }

    private TextView label(String text, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(GREY);
        e.setTextColor(TEXT);
        e.setTextSize(17);
        e.setBackground(shape(FIELD, 10, OUTLINE));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private Button button(String text, boolean strong, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTextColor(strong ? ON_ACCENT : TEXT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(52));
        b.setMinimumHeight(dp(52));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setStateListAnimator(null);
        GradientDrawable fill = strong ? shape(ACCENT, 12, 0) : shape(CARD, 12, OUTLINE);
        b.setBackground(new RippleDrawable(
                ColorStateList.valueOf(strong ? 0x33000000 : 0x33FFFFFF), fill, null));
        b.setOnClickListener(onClick);
        return b;
    }

    private GradientDrawable shape(int color, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != Color.TRANSPARENT) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private LinearLayout.LayoutParams spaced(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(wordsBox.getWindowToken(), 0);
        wordsBox.clearFocus();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
