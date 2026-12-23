package app.mocklocation;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Teleport v3.0 — new design (Main.dc.html): full-screen MapLibre map,
 * "Teleport" + Night/Day/Satellite pill, search field, dashed
 * "Tap to drop a pin" pill, bottom sheet (title / coords / Start /
 * Map-Routes-Favourites-Settings line-icon nav). Routes opens the
 * walk joystick + coordinates sheet, Favourites the favourite sheet,
 * Settings the setup/details sheet, Map closes sheets.
 * No presets, no default pin, no root.
 */
public class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_CURRENT_LOCATION = 1002;
    private static final long LOCATION_TIMEOUT_MS = 12000;
    private static final long FRESH_LOCATION_MS = 30000;
    private static final double WALK_SPEED_MPS = 1.4;

    private static final PathInterpolator EASE_OUT =
            new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    // Design palette (copied from Main.dc.html).
    private static final int SHEET = 0xFF0A1024;
    private static final int MAP_BG = 0xFF0E2A52;
    private static final int BORDER = 0xFF3A466E;
    private static final int GREEN = 0xFF2DF59A;
    private static final int ON_GREEN = 0xFF06210F;
    private static final int MUTED = 0xFFC3C9E6;
    private static final int DISABLED_BG = 0xFF2A3353;
    private static final int STOP_RED = 0xFFC62839;
    private static final int PANEL_INPUT = 0xFF141C38;
    private static final int HINT = 0xFF8E97BC;

    private static final int TAB_MAP = 0;
    private static final int TAB_ROUTES = 1;
    private static final int TAB_FAVOURITES = 2;
    private static final int TAB_SETTINGS = 3;

    private WebView webView;
    private EditText searchInput;
    private EditText latInput;
    private EditText lngInput;
    private EditText accuracyInput;
    private TextView sheetTitle;
    private TextView sheetSub;
    private TextView favText;
    private Button startButton;
    private Button modeButton;
    private Button dashedPill;
    private LinearLayout bottomSheet;
    private LinearLayout topBox;
    private FrameLayout currentLocationButton;
    private final ScrollView[] panels = new ScrollView[4];
    private final LinearLayout[] navItems = new LinearLayout[4];
    private final IconView[] navIcons = new IconView[4];
    private final TextView[] navLabels = new TextView[4];

    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable moveRunnable;
    private Runnable statusRevert;
    private boolean mapReady = false;
    private int activeTab = TAB_MAP;
    private String mapLayer = "night";
    private String currentPlaceName = "";
    private String statusOverride = null;

    private boolean locating = false;
    private boolean pendingPlacePinAtCurrent = false;
    // Show current location first on every fresh app open (no auto pin).
    private boolean initialLocatePending = false;
    private LocationListener realLocationListener;
    private Runnable locationTimeout;

    private int insetTop = 0;
    private int insetBottom = 0;
    private int insetLeft = 0;
    private int insetRight = 0;

    // Map centre only (India/UAE region) until the user places a pin.
    private double currentLat = 23.0;
    private double currentLng = 66.0;
    private boolean pinPlaced = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("teleport", MODE_PRIVATE);
        mapLayer = prefs.getString("map_layer_v3", "night");
        if (!mapLayer.equals("night") && !mapLayer.equals("day")
                && !mapLayer.equals("satellite")) {
            mapLayer = "night";
        }
        if (MockService.running) {
            try {
                currentLat = Double.parseDouble(prefs.getString("lat", "23.0"));
                currentLng = Double.parseDouble(prefs.getString("lng", "66.0"));
                pinPlaced = true;
            } catch (Exception ignored) {
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        requestHighRefreshRate();
        // Fresh open only (not rotation/recreate): centre on the user first.
        // If a mock is already running, show that pin instead (see
        // maybeInitialLocate) so we never fight the fake location.
        initialLocatePending = savedInstanceState == null;
        buildUi();
        requestNeededPermissions();
        updateStatus();
        if (!prefs.getBoolean("guide_seen_v3", false)) {
            prefs.edit().putBoolean("guide_seen_v3", true).apply();
            selectTab(TAB_SETTINGS);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLocating();
        stopMoving();
    }

    /** Highest panel refresh rate (90/120Hz) where supported. */
    private void requestHighRefreshRate() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.Display display = getDisplay();
                if (display != null) {
                    android.view.Display.Mode best = null;
                    for (android.view.Display.Mode mode : display.getSupportedModes()) {
                        if (best == null
                                || mode.getRefreshRate() > best.getRefreshRate()) {
                            best = mode;
                        }
                    }
                    if (best != null && best.getRefreshRate() > 60f) {
                        android.view.WindowManager.LayoutParams attrs =
                                getWindow().getAttributes();
                        attrs.preferredDisplayModeId = best.getModeId();
                        getWindow().setAttributes(attrs);
                        try {
                            View decor = getWindow().getDecorView();
                            decor.getClass().getMethod("setFrameRate",
                                    float.class, int.class).invoke(decor,
                                    best.getRefreshRate(), 1);
                        } catch (Exception ignoredHint) {
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private Typeface font(boolean bold) {
        // Inter feel: system sans at medium/bold weights.
        return Typeface.create("sans-serif-medium",
                bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    private TextView label(String text, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setTypeface(font(bold));
        view.setIncludeFontPadding(false);
        return view;
    }

    private Drawable roundedBg(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Drawable borderedBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), strokeColor);
        return g;
    }

    private void addPressAnimation(View view) {
        view.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90)
                        .setInterpolator(EASE_OUT).start();
            } else if (event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(EASE_OUT).start();
            }
            return false;
        });
    }

    private LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMargin);
        return params;
    }

    private LinearLayout.LayoutParams weightWrap() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.leftMargin = dp(4);
        params.rightMargin = dp(4);
        return params;
    }

    private EditText panelInput(String hint, String value) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setText(value);
        edit.setTextColor(Color.WHITE);
        edit.setHintTextColor(HINT);
        edit.setTextSize(15);
        edit.setTypeface(font(false));
        edit.setSingleLine(true);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        edit.setBackground(borderedBg(PANEL_INPUT, 14, BORDER));
        edit.setPadding(dp(14), dp(12), dp(14), dp(12));
        edit.setMinHeight(dp(52));
        return edit;
    }

    private Button panelButton(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(font(true));
        button.setTextColor(primary ? ON_GREEN : Color.WHITE);
        button.setBackground(roundedBg(primary ? GREEN : DISABLED_BG, 25));
        button.setMinHeight(dp(50));
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        button.setStateListAnimator(null);
        addPressAnimation(button);
        return button;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    // ---------- Untitled UI line icons (@untitledui/icons v0.0.23) ----------
    // Actual SVG path data from the official package, 24 grid, 2px stroke,
    // round caps/joins. Used under the Untitled UI licence (personal and
    // commercial project use allowed; icons may not be sold/distributed
    // as an icon library). See README.

    private static class IconView extends View {
        static final int MAP = 0;
        static final int ROUTES = 1;
        static final int STAR = 2;
        static final int SETTINGS = 3;
        static final int CHEVRON_UP = 4;
        static final int CHEVRON_DOWN = 5;
        static final int CHEVRON_LEFT = 6;
        static final int CHEVRON_RIGHT = 7;
        static final int CROSSHAIR = 8;
        static final int COMPASS = 9;
        static final int SEARCH = 10;
        static final int PLAY = 11;
        static final int STOP = 12;
        static final int LAYERS = 13;

        // Untitled UI path data: Map01, Route, Star01, Settings01,
        // Target01, Compass01, SearchMd, Play, Stop, LayersTwo01.
        private static final String[] PATHS = {
            // MAP (Map01)
            "m9 18-7 4V6l7-4m0 16 7 4m-7-4V2m7 20 6-4V2l-6 4m0 16V6m0 0L9 2",
            // ROUTES (Route)
            "M11.5 5h.434c3.048 0 4.571 0 5.15.547a2 2 0 0 1 .586 1.845c-.156.781-1.4 1.66-3.888 3.42l-4.064 2.876c-2.488 1.76-3.732 2.639-3.888 3.42a2 2 0 0 0 .586 1.845c.579.547 2.102.547 5.15.547h.934M8 5a3 3 0 1 1-6 0 3 3 0 0 1 6 0Zm14 14a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
            // STAR (Star01)
            "M11.283 3.453c.23-.467.345-.7.502-.775a.5.5 0 0 1 .43 0c.157.075.272.308.502.775l2.187 4.43c.068.138.102.207.152.26a.502.502 0 0 0 .155.114c.067.03.143.042.295.064l4.891.715c.515.075.773.113.892.238a.5.5 0 0 1 .133.41c-.023.172-.21.353-.582.716l-3.54 3.446c-.11.108-.165.162-.2.226a.5.5 0 0 0-.06.183c-.009.072.004.148.03.3l.835 4.867c.088.514.132.77.05.922a.5.5 0 0 1-.349.253c-.17.032-.4-.09-.862-.332l-4.373-2.3c-.136-.07-.204-.107-.276-.12a.498.498 0 0 0-.192 0c-.072.013-.14.05-.276.12l-4.373 2.3c-.461.243-.692.364-.862.332a.5.5 0 0 1-.348-.253c-.083-.152-.039-.409.05-.922l.834-4.867c.026-.152.039-.228.03-.3a.5.5 0 0 0-.06-.184c-.035-.063-.09-.117-.2-.225L3.16 10.4c-.373-.363-.56-.544-.582-.716a.5.5 0 0 1 .132-.41c.12-.125.377-.163.892-.238l4.891-.715c.152-.022.228-.034.295-.064a.5.5 0 0 0 .155-.113c.05-.054.084-.123.152-.26l2.187-4.43Z",
            // SETTINGS (Settings01)
            "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z M18.727 14.727a1.5 1.5 0 0 0 .3 1.655l.055.054a1.816 1.816 0 0 1 0 2.573 1.818 1.818 0 0 1-2.573 0l-.055-.055a1.5 1.5 0 0 0-1.654-.3 1.5 1.5 0 0 0-.91 1.373v.155a1.818 1.818 0 1 1-3.636 0V20.1a1.5 1.5 0 0 0-.981-1.373 1.5 1.5 0 0 0-1.655.3l-.054.055a1.818 1.818 0 0 1-3.106-1.287 1.818 1.818 0 0 1 .533-1.286l.054-.055a1.5 1.5 0 0 0 .3-1.654 1.5 1.5 0 0 0-1.372-.91h-.155a1.818 1.818 0 1 1 0-3.636H3.9a1.5 1.5 0 0 0 1.373-.981 1.5 1.5 0 0 0-.3-1.655l-.055-.054A1.818 1.818 0 1 1 7.491 4.99l.054.054a1.5 1.5 0 0 0 1.655.3h.073a1.5 1.5 0 0 0 .909-1.372v-.155a1.818 1.818 0 0 1 3.636 0V3.9a1.499 1.499 0 0 0 .91 1.373 1.5 1.5 0 0 0 1.654-.3l.054-.055a1.817 1.817 0 0 1 2.573 0 1.819 1.819 0 0 1 0 2.573l-.055.054a1.5 1.5 0 0 0-.3 1.655v.073a1.5 1.5 0 0 0 1.373.909h.155a1.818 1.818 0 0 1 0 3.636H20.1a1.499 1.499 0 0 0-1.373.91Z",
            // CHEVRON_UP / DOWN / LEFT / RIGHT (simple, same grid/stroke)
            "m5 15 7-7 7 7",
            "m5 9 7 7 7-7",
            "m15 5-7 7 7 7",
            "m9 5 7 7-7 7",
            // CROSSHAIR (Target01)
            "M22 12c0 5.523-4.477 10-10 10m10-10c0-5.523-4.477-10-10-10m10 10h-4m-6 10C6.477 22 2 17.523 2 12m10 10v-4M2 12C2 6.477 6.477 2 12 2M2 12h4m6-10v4",
            // COMPASS (Compass01)
            "M22 12c0 5.523-4.477 10-10 10m10-10c0-5.523-4.477-10-10-10m10 10h-2m-8 10C6.477 22 2 17.523 2 12m10 10v-2M2 12C2 6.477 6.477 2 12 2M2 12h2m8-10v2m7.071 15.071-1.414-1.414M6.343 6.343 4.93 4.93m12.728 1.414L19.07 4.93M4.93 19.07l1.414-1.414M8 12l2.5-1.5L12 8l1.5 2.5L16 12l-2.5 1.5L12 16l-1.5-2.5L8 12Z",
            // SEARCH (SearchMd)
            "m21 21-4.35-4.35M19 11a8 8 0 1 1-16 0 8 8 0 0 1 16 0Z",
            // PLAY (Play)
            "M5 4.99c0-.972 0-1.457.202-1.725a1 1 0 0 1 .738-.395c.335-.02.74.25 1.548.788l10.515 7.01c.668.446 1.002.668 1.118.949a1 1 0 0 1 0 .766c-.116.28-.45.503-1.118.948l-10.515 7.01c-.809.54-1.213.809-1.548.789a1 1 0 0 1-.738-.395C5 20.467 5 19.98 5 19.01V4.99Z",
            // STOP (Stop)
            "M3 7.8c0-1.68 0-2.52.327-3.162a3 3 0 0 1 1.311-1.311C5.28 3 6.12 3 7.8 3h8.4c1.68 0 2.52 0 3.162.327a3 3 0 0 1 1.311 1.311C21 5.28 21 6.12 21 7.8v8.4c0 1.68 0 2.52-.327 3.162a3 3 0 0 1-1.311 1.311C18.72 21 17.88 21 16.2 21H7.8c-1.68 0-2.52 0-3.162-.327a3 3 0 0 1-1.311-1.311C3 18.72 3 17.88 3 16.2V7.8Z",
            // LAYERS (LayersTwo01)
            "m2 14.5 9.642 4.821c.131.066.197.099.266.111.06.012.123.012.184 0 .069-.012.135-.045.266-.11L22 14.5m-20-5 9.642-4.821c.131-.066.197-.098.266-.111a.5.5 0 0 1 .184 0c.069.013.135.045.266.111L22 9.5l-9.642 4.821a1.028 1.028 0 0 1-.266.111.501.501 0 0 1-.184 0c-.069-.012-.135-.045-.266-.11L2 9.5Z"
        };

        private final int type;
        private int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(Context context, int type, int color) {
            super(context);
            this.type = type;
            this.color = color;
        }

        void setIconColor(int newColor) {
            color = newColor;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            drawIcon(canvas, type, color, 0, 0, getWidth(), getHeight(), paint);
        }

        static void drawIcon(Canvas canvas, int type, int color,
                             float left, float top, float width, float height,
                             Paint paint) {
            float u = Math.min(width, height) / 24f;
            float ox = left + (width - 24f * u) / 2f;
            float oy = top + (height - 24f * u) / 2f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * u);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            canvas.drawPath(parseSvgPath(PATHS[type], ox, oy, u), paint);
        }

        /** Minimal SVG path parser: M/m L/l H/h V/v C/c A/a Z/z. */
        static Path parseSvgPath(String d, float ox, float oy, float u) {
            Path path = new Path();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([MmLlHhVvCcAaZz])|(-?\\d*\\.?\\d+(?:[eE][-+]?\\d+)?)")
                    .matcher(d);
            java.util.List<Object> tokens = new java.util.ArrayList<>();
            while (m.find()) {
                if (m.group(1) != null) tokens.add(m.group(1).charAt(0));
                else tokens.add(Float.parseFloat(m.group(2)));
            }
            float cx = 0, cy = 0, sx = 0, sy = 0;
            char cmd = 0;
            int i = 0;
            while (i < tokens.size()) {
                Object t = tokens.get(i);
                if (t instanceof Character) {
                    cmd = (Character) t;
                    i++;
                    if (cmd == 'Z' || cmd == 'z') {
                        path.close();
                        cx = sx; cy = sy;
                        continue;
                    }
                }
                boolean rel = Character.isLowerCase(cmd);
                switch (Character.toUpperCase(cmd)) {
                    case 'M': {
                        float x = (Float) tokens.get(i++);
                        float y = (Float) tokens.get(i++);
                        if (rel) { x += cx; y += cy; }
                        cx = x; cy = y; sx = x; sy = y;
                        path.moveTo(ox + cx * u, oy + cy * u);
                        cmd = rel ? 'l' : 'L';
                        break;
                    }
                    case 'L': {
                        float x = (Float) tokens.get(i++);
                        float y = (Float) tokens.get(i++);
                        if (rel) { x += cx; y += cy; }
                        cx = x; cy = y;
                        path.lineTo(ox + cx * u, oy + cy * u);
                        break;
                    }
                    case 'H': {
                        float x = (Float) tokens.get(i++);
                        if (rel) x += cx;
                        cx = x;
                        path.lineTo(ox + cx * u, oy + cy * u);
                        break;
                    }
                    case 'V': {
                        float y = (Float) tokens.get(i++);
                        if (rel) y += cy;
                        cy = y;
                        path.lineTo(ox + cx * u, oy + cy * u);
                        break;
                    }
                    case 'C': {
                        float x1 = (Float) tokens.get(i++);
                        float y1 = (Float) tokens.get(i++);
                        float x2 = (Float) tokens.get(i++);
                        float y2 = (Float) tokens.get(i++);
                        float x = (Float) tokens.get(i++);
                        float y = (Float) tokens.get(i++);
                        if (rel) {
                            x1 += cx; y1 += cy; x2 += cx; y2 += cy;
                            x += cx; y += cy;
                        }
                        path.cubicTo(ox + x1 * u, oy + y1 * u,
                                ox + x2 * u, oy + y2 * u,
                                ox + x * u, oy + y * u);
                        cx = x; cy = y;
                        break;
                    }
                    case 'A': {
                        float rx = (Float) tokens.get(i++);
                        float ry = (Float) tokens.get(i++);
                        float rot = (Float) tokens.get(i++);
                        float large = (Float) tokens.get(i++);
                        float sweep = (Float) tokens.get(i++);
                        float x = (Float) tokens.get(i++);
                        float y = (Float) tokens.get(i++);
                        if (rel) { x += cx; y += cy; }
                        arcTo(path, cx, cy, rx, ry, rot,
                                large != 0, sweep != 0, x, y, ox, oy, u);
                        cx = x; cy = y;
                        break;
                    }
                    default:
                        i++;
                        break;
                }
            }
            return path;
        }

        /** SVG endpoint-to-centre arc conversion (rotation 0 in our icons). */
        private static void arcTo(Path path, float x1, float y1,
                                  float rx, float ry, float rot,
                                  boolean largeArc, boolean sweep,
                                  float x2, float y2,
                                  float ox, float oy, float u) {
            if (rx == 0 || ry == 0 || (x1 == x2 && y1 == y2)) {
                path.lineTo(ox + x2 * u, oy + y2 * u);
                return;
            }
            rx = Math.abs(rx); ry = Math.abs(ry);
            double dx = (x1 - x2) / 2.0, dy = (y1 - y2) / 2.0;
            double lambda = dx * dx / (rx * rx) + dy * dy / (ry * ry);
            if (lambda > 1) {
                double s = Math.sqrt(lambda);
                rx *= s; ry *= s;
            }
            double num = rx * rx * ry * ry - rx * rx * dy * dy
                    - ry * ry * dx * dx;
            double den = rx * rx * dy * dy + ry * ry * dx * dx;
            double co = Math.sqrt(Math.max(0, num / den));
            if (largeArc == sweep) co = -co;
            double cxp = co * rx * dy / ry;
            double cyp = -co * ry * dx / rx;
            double cx = cxp + (x1 + x2) / 2.0;
            double cy = cyp + (y1 + y2) / 2.0;
            double startAngle = Math.toDegrees(Math.atan2(
                    (dy - cyp) / ry, (dx - cxp) / rx));
            double endAngle = Math.toDegrees(Math.atan2(
                    (-dy - cyp) / ry, (-dx - cxp) / rx));
            double sweepAngle = endAngle - startAngle;
            if (sweep && sweepAngle < 0) sweepAngle += 360;
            if (!sweep && sweepAngle > 0) sweepAngle -= 360;
            RectF rect = new RectF(
                    (float) (ox + (cx - rx) * u), (float) (oy + (cy - ry) * u),
                    (float) (ox + (cx + rx) * u), (float) (oy + (cy + ry) * u));
            path.arcTo(rect, (float) startAngle, (float) sweepAngle, false);
        }
    }

    /** Untitled UI icon as a Drawable (search field / pills / Start). */
    private class IconDrawable extends Drawable {
        private final int type;
        private final int color;
        private final int sizePx;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconDrawable(int type, int color, int sizePx) {
            this.type = type;
            this.color = color;
            this.sizePx = sizePx;
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            IconView.drawIcon(canvas, type, color, b.left, b.top,
                    b.width(), b.height(), paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) {
            paint.setColorFilter(cf);
        }
        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
        @Override public int getIntrinsicWidth() { return sizePx; }
        @Override public int getIntrinsicHeight() { return sizePx; }
    }

    // ---------- UI ----------

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(MAP_BG);

        // Full-screen real map.
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadsImagesAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(
                    WebView.RENDERER_PRIORITY_IMPORTANT, true);
        }
        webView.setBackgroundColor(MAP_BG);
        webView.addJavascriptInterface(new MapBridge(), "Android");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                mapReady = true;
                positionAboveSheet();
                if (pinPlaced) movePin(currentLat, currentLng,
                        MockService.running ? 15 : 11);
                updateAccuracyCircle();
                maybeInitialLocate();
            }
        });
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        webView.loadUrl("file:///android_asset/map.html?lat=" + currentLat
                + "&lng=" + currentLng
                + "&zoom=" + (pinPlaced ? 15 : 4)
                + "&pin=" + (pinPlaced ? 1 : 0)
                + "&layer=" + mapLayer
                + "&accuracy=" + prefs.getString("accuracy", "5"));

        // Top: Teleport + mode pill, then search (16px sides, 10px gap).
        topBox = new LinearLayout(this);
        topBox.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.leftMargin = dp(16);
        topParams.rightMargin = dp(16);
        topParams.topMargin = dp(20);
        topBox.setLayoutParams(topParams);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("Teleport", 22, Color.WHITE, true);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modeButton = new Button(this);
        modeButton.setAllCaps(false);
        modeButton.setTextSize(14);
        modeButton.setTypeface(font(true));
        modeButton.setTextColor(Color.WHITE);
        modeButton.setBackground(roundedBg(SHEET, 22));
        modeButton.setMinHeight(dp(44));
        modeButton.setMinWidth(0);
        modeButton.setPadding(dp(16), 0, dp(16), 0);
        modeButton.setStateListAnimator(null);
        modeButton.setContentDescription(
                "Map style. Tap to cycle Night, Day, Satellite.");
        modeButton.setCompoundDrawablesWithIntrinsicBounds(
                new IconDrawable(IconView.LAYERS, Color.WHITE, dp(18)),
                null, null, null);
        modeButton.setCompoundDrawablePadding(dp(8));
        modeButton.setOnClickListener(v -> cycleMode());
        modeButton.setOnLongClickListener(v -> {
            cycleMode();
            return true;
        });
        addPressAnimation(modeButton);
        titleRow.addView(modeButton);
        topBox.addView(titleRow);

        searchInput = new EditText(this);
        searchInput.setHint("Search a place or enter coordinates");
        searchInput.setHintTextColor(HINT);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(15);
        searchInput.setTypeface(font(false));
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setBackground(borderedBg(SHEET, 16, BORDER));
        searchInput.setPadding(dp(16), 0, dp(16), 0);
        searchInput.setMinHeight(dp(52));
        LinearLayout.LayoutParams searchParams = matchWrap(10);
        searchParams.height = dp(52);
        searchInput.setLayoutParams(searchParams);
        searchInput.setCompoundDrawablesWithIntrinsicBounds(
                new IconDrawable(IconView.SEARCH, HINT, dp(20)),
                null, null, null);
        searchInput.setCompoundDrawablePadding(dp(10));
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            searchPlace();
            return true;
        });
        topBox.addView(searchInput);
        root.addView(topBox);

        // Centre dashed pill, only when no pin.
        dashedPill = new Button(this);
        dashedPill.setText("Tap to drop a pin");
        dashedPill.setAllCaps(false);
        dashedPill.setTextSize(14);
        dashedPill.setTypeface(font(true));
        dashedPill.setTextColor(Color.WHITE);
        GradientDrawable dashed = new GradientDrawable();
        dashed.setColor(SHEET);
        dashed.setCornerRadius(dp(24));
        dashed.setStroke(dp(1), GREEN, dp(6), dp(4));
        dashedPill.setBackground(dashed);
        dashedPill.setMinHeight(dp(48));
        dashedPill.setStateListAnimator(null);
        FrameLayout.LayoutParams dashedParams = new FrameLayout.LayoutParams(
                dp(180), dp(48));
        dashedParams.gravity = Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL;
        dashedParams.bottomMargin = dp(190);
        dashedPill.setLayoutParams(dashedParams);
        dashedPill.setOnClickListener(v -> dropPinAtMapCentre());
        addPressAnimation(dashedPill);
        root.addView(dashedPill);

        // Current-location small dark circle above the sheet, right side.
        currentLocationButton = new FrameLayout(this);
        currentLocationButton.setBackground(borderedBg(SHEET, 24, BORDER));
        currentLocationButton.setElevation(dp(6));
        currentLocationButton.setContentDescription(
                "Current location. Tap to centre on your real location. "
                        + "Long press to place the pin there.");
        IconView crosshair = new IconView(this, IconView.CROSSHAIR, GREEN);
        FrameLayout.LayoutParams crossParams =
                new FrameLayout.LayoutParams(dp(24), dp(24));
        crossParams.gravity = Gravity.CENTER;
        currentLocationButton.addView(crosshair, crossParams);
        FrameLayout.LayoutParams currentParams =
                new FrameLayout.LayoutParams(dp(48), dp(48));
        currentParams.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        currentParams.rightMargin = dp(16);
        currentParams.bottomMargin = dp(232);
        currentLocationButton.setLayoutParams(currentParams);
        currentLocationButton.setOnClickListener(v -> goToCurrentLocation(false));
        currentLocationButton.setOnLongClickListener(v -> {
            goToCurrentLocation(true);
            return true;
        });
        addPressAnimation(currentLocationButton);
        root.addView(currentLocationButton);

        // Bottom sheet.
        bottomSheet = new LinearLayout(this);
        bottomSheet.setOrientation(LinearLayout.VERTICAL);
        bottomSheet.setBackground(roundedBg(SHEET, 28));
        bottomSheet.setElevation(dp(10));
        bottomSheet.setPadding(dp(14), dp(18), dp(14), dp(10));
        FrameLayout.LayoutParams sheetParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetParams.gravity = Gravity.BOTTOM;
        sheetParams.leftMargin = dp(12);
        sheetParams.rightMargin = dp(12);
        sheetParams.bottomMargin = dp(12);
        bottomSheet.setLayoutParams(sheetParams);

        LinearLayout sheetText = new LinearLayout(this);
        sheetText.setOrientation(LinearLayout.VERTICAL);
        sheetText.setPadding(dp(6), 0, dp(6), 0);
        sheetTitle = label("Where to?", 18, Color.WHITE, true);
        sheetText.addView(sheetTitle);
        sheetSub = label("Search or tap the map to choose a spot",
                14, MUTED, false);
        LinearLayout.LayoutParams subParams = matchWrap(4);
        sheetSub.setLayoutParams(subParams);
        sheetSub.setMaxLines(2);
        sheetSub.setEllipsize(TextUtils.TruncateAt.END);
        sheetText.addView(sheetSub);
        bottomSheet.addView(sheetText);

        startButton = new Button(this);
        startButton.setText("Start");
        startButton.setAllCaps(false);
        startButton.setTextSize(17);
        startButton.setTypeface(font(true));
        startButton.setStateListAnimator(null);
        LinearLayout.LayoutParams startParams = matchWrap(14);
        startParams.height = dp(54);
        startButton.setLayoutParams(startParams);
        startButton.setOnClickListener(v -> toggleMock());
        addPressAnimation(startButton);
        bottomSheet.addView(startButton);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setLayoutParams(matchWrap(14));
        String[] navNames = {"Map", "Routes", "Favourites", "Settings"};
        int[] navIconTypes = {IconView.MAP, IconView.ROUTES,
                IconView.STAR, IconView.SETTINGS};
        for (int i = 0; i < 4; i++) {
            final int tab = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumWidth(dp(80));
            item.setMinimumHeight(dp(48));
            item.setContentDescription(navNames[i]);
            IconView icon = new IconView(this, navIconTypes[i], MUTED);
            item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView navLabel = label(navNames[i], 12, MUTED, true);
            LinearLayout.LayoutParams navLabelParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            navLabelParams.topMargin = dp(4);
            navLabel.setLayoutParams(navLabelParams);
            item.addView(navLabel);
            item.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            item.setOnClickListener(v -> {
                if (tab == TAB_MAP) selectTab(TAB_MAP);
                else selectTab(activeTab == tab ? TAB_MAP : tab);
            });
            addPressAnimation(item);
            navItems[i] = item;
            navIcons[i] = icon;
            navLabels[i] = navLabel;
            nav.addView(item);
        }
        bottomSheet.addView(nav);
        root.addView(bottomSheet);

        // Sheets above the bottom sheet.
        panels[TAB_ROUTES] = buildPanel(buildRoutesPanel());
        panels[TAB_FAVOURITES] = buildPanel(buildFavouritesPanel());
        panels[TAB_SETTINGS] = buildPanel(buildSettingsPanel());
        for (int i = 1; i < 4; i++) root.addView(panels[i]);

        bottomSheet.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, orr, ob) -> positionAboveSheet());

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout());
                insetTop = bars.top;
                insetBottom = bars.bottom;
                insetLeft = bars.left;
                insetRight = bars.right;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
                insetLeft = insets.getSystemWindowInsetLeft();
                insetRight = insets.getSystemWindowInsetRight();
            }
            FrameLayout.LayoutParams tp =
                    (FrameLayout.LayoutParams) topBox.getLayoutParams();
            tp.topMargin = insetTop + dp(12);
            tp.leftMargin = dp(16) + insetLeft;
            tp.rightMargin = dp(16) + insetRight;
            topBox.setLayoutParams(tp);
            FrameLayout.LayoutParams sp =
                    (FrameLayout.LayoutParams) bottomSheet.getLayoutParams();
            sp.bottomMargin = insetBottom + dp(12);
            sp.leftMargin = dp(12) + insetLeft;
            sp.rightMargin = dp(12) + insetRight;
            bottomSheet.setLayoutParams(sp);
            positionAboveSheet();
            return insets;
        });

        setContentView(root);
        root.requestApplyInsets();

        for (View v : new View[]{topBox, bottomSheet, dashedPill,
                currentLocationButton}) {
            v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        // Gentle entrance.
        topBox.setAlpha(0f);
        topBox.setTranslationY(-dp(10));
        topBox.animate().alpha(1f).translationY(0).setDuration(420)
                .setInterpolator(EASE_OUT).start();
        bottomSheet.setAlpha(0f);
        bottomSheet.setTranslationY(dp(18));
        bottomSheet.animate().alpha(1f).translationY(0).setDuration(480)
                .setInterpolator(EASE_OUT).start();

        refreshModeButton();
        refreshSheet();
    }

    /** Keep panels + current-location button clear above the sheet. */
    private void positionAboveSheet() {
        if (bottomSheet == null) return;
        int sheetTop = insetBottom + dp(12) + bottomSheet.getHeight();
        // Tell the map where the sheet top is so its zoom/compass stack
        // sits above the current-location button (48dp + 12dp gaps)
        // instead of overlapping it. CSS px == dp in the WebView.
        if (mapReady && webView != null && bottomSheet.getHeight() > 0) {
            int sheetTopDp = Math.round(sheetTop
                    / getResources().getDisplayMetrics().density);
            webView.evaluateJavascript(
                    "if(window.setSheetTop){setSheetTop(" + sheetTopDp + ");}",
                    null);
        }
        if (currentLocationButton != null) {
            FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams)
                    currentLocationButton.getLayoutParams();
            cp.bottomMargin = sheetTop + dp(12);
            cp.rightMargin = dp(16) + insetRight;
            currentLocationButton.setLayoutParams(cp);
        }
        for (int i = 1; i < 4; i++) {
            if (panels[i] == null) continue;
            FrameLayout.LayoutParams pp =
                    (FrameLayout.LayoutParams) panels[i].getLayoutParams();
            pp.bottomMargin = sheetTop + dp(12);
            pp.leftMargin = dp(12) + insetLeft;
            pp.rightMargin = dp(12) + insetRight;
            pp.topMargin = insetTop + dp(130);
            panels[i].setLayoutParams(pp);
        }
    }

    private ScrollView buildPanel(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.setVisibility(View.GONE);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM;
        params.leftMargin = dp(12);
        params.rightMargin = dp(12);
        params.bottomMargin = dp(232);
        params.topMargin = dp(150);
        scroll.setLayoutParams(params);
        scroll.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        return scroll;
    }

    private LinearLayout panelShell(String title, String sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(borderedBg(SHEET, 28, BORDER));
        box.setElevation(dp(10));
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.addView(label(title, 18, Color.WHITE, true));
        TextView subView = label(sub, 14, MUTED, false);
        subView.setLayoutParams(matchWrap(4));
        subView.setLineSpacing(dp(2), 1f);
        box.addView(subView);
        return box;
    }

    private LinearLayout buildRoutesPanel() {
        LinearLayout box = panelShell("Routes",
                "Walk with the pad, or jump to exact coordinates.");
        LinearLayout coords = new LinearLayout(this);
        coords.setOrientation(LinearLayout.HORIZONTAL);
        coords.setLayoutParams(matchWrap(14));
        latInput = panelInput("Latitude", pinPlaced ? format(currentLat) : "");
        lngInput = panelInput("Longitude", pinPlaced ? format(currentLng) : "");
        coords.addView(latInput, weightWrap());
        coords.addView(lngInput, weightWrap());
        box.addView(coords);

        Button goButton = panelButton("Go to coordinates", true);
        goButton.setLayoutParams(matchWrap(10));
        goButton.setOnClickListener(v -> {
            if (readInputs()) {
                currentPlaceName = "";
                placePin(currentLat, currentLng, 13);
                setStatus("Pin placed. Tap Start.", false);
            }
        });
        box.addView(goButton);

        LinearLayout lower = new LinearLayout(this);
        lower.setOrientation(LinearLayout.HORIZONTAL);
        lower.setLayoutParams(matchWrap(16));
        LinearLayout accuracyBox = new LinearLayout(this);
        accuracyBox.setOrientation(LinearLayout.VERTICAL);
        accuracyBox.addView(label("Accuracy (metres)", 13, MUTED, true));
        accuracyInput = panelInput("5", prefs.getString("accuracy", "5"));
        accuracyInput.setLayoutParams(matchWrap(6));
        accuracyInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                updateAccuracyCircle();
                if (MockService.running) sendUpdate();
            }
        });
        accuracyBox.addView(accuracyInput);
        TextView help = label("Hold the pad to walk at 1.4 m/s.",
                12, MUTED, false);
        help.setLayoutParams(matchWrap(10));
        help.setLineSpacing(dp(2), 1f);
        accuracyBox.addView(help);
        lower.addView(accuracyBox, weightWrap());

        LinearLayout joyBox = new LinearLayout(this);
        joyBox.setOrientation(LinearLayout.VERTICAL);
        joyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView joyLabel = label("Move", 13, MUTED, true);
        joyLabel.setGravity(Gravity.CENTER);
        joyBox.addView(joyLabel);
        joyBox.addView(buildJoystick());
        lower.addView(joyBox, weightWrap());
        box.addView(lower);
        return box;
    }

    private LinearLayout buildFavouritesPanel() {
        LinearLayout box = panelShell("Favourites",
                "Save this pin, jump back to it any time.");
        favText = label("", 14, MUTED, false);
        favText.setLayoutParams(matchWrap(14));
        box.addView(favText);
        Button goFav = panelButton("Go to favourite", true);
        goFav.setLayoutParams(matchWrap(12));
        goFav.setOnClickListener(v -> goFavourite());
        box.addView(goFav);
        Button saveFav = panelButton("Save current pin as favourite", false);
        saveFav.setLayoutParams(matchWrap(10));
        saveFav.setOnClickListener(v -> saveFavourite());
        box.addView(saveFav);
        return box;
    }

    private LinearLayout buildSettingsPanel() {
        LinearLayout box = panelShell("Settings",
                "Easy setup — no root needed.");
        TextView steps = label(
                "1. Settings > About phone > tap Build number 7 times\n"
                        + "2. Settings > Developer Options > Mock location app > Teleport\n"
                        + "3. Come back here, tap the map, press Start",
                14, MUTED, false);
        steps.setLayoutParams(matchWrap(14));
        steps.setLineSpacing(dp(4), 1f);
        box.addView(steps);
        Button openDev = panelButton("Open Developer Options", true);
        openDev.setLayoutParams(matchWrap(14));
        openDev.setOnClickListener(v -> {
            try {
                startActivity(new Intent(
                        android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Exception e) {
                toast("Open Settings > Developer Options manually");
            }
        });
        box.addView(openDev);
        TextView note = label(
                "Map style: tap the Night / Day / Satellite pill at the top. "
                        + "Some apps and games can detect mock locations.",
                12, MUTED, false);
        note.setLayoutParams(matchWrap(12));
        note.setLineSpacing(dp(2), 1f);
        box.addView(note);
        TextView credit = label(
                "Map data: OpenFreeMap \u00b7 OpenMapTiles \u00b7 "
                        + "\u00a9 OpenStreetMap contributors. "
                        + "Satellite: Esri, Maxar, Earthstar Geographics.",
                11, MUTED, false);
        credit.setLayoutParams(matchWrap(12));
        credit.setLineSpacing(dp(2), 1f);
        box.addView(credit);
        return box;
    }

    private void selectTab(int tab) {
        activeTab = tab;
        for (int i = 1; i < 4; i++) {
            if (panels[i] == null) continue;
            if (i == tab) {
                panels[i].setVisibility(View.VISIBLE);
                panels[i].setAlpha(0f);
                panels[i].setTranslationY(dp(16));
                panels[i].animate().cancel();
                panels[i].animate().alpha(1f).translationY(0)
                        .setDuration(320).setInterpolator(EASE_OUT).start();
            } else if (panels[i].getVisibility() == View.VISIBLE) {
                final ScrollView panel = panels[i];
                panel.animate().cancel();
                panel.animate().alpha(0f).translationY(dp(16))
                        .setDuration(200).setInterpolator(EASE_OUT)
                        .withEndAction(() -> {
                            panel.setVisibility(View.GONE);
                            panel.setAlpha(1f);
                            panel.setTranslationY(0);
                        }).start();
            }
        }
        if (tab == TAB_FAVOURITES) refreshFavText();
        refreshNav();
    }

    private void refreshNav() {
        for (int i = 0; i < 4; i++) {
            int color = i == activeTab ? GREEN : MUTED;
            if (navIcons[i] != null) navIcons[i].setIconColor(color);
            if (navLabels[i] != null) navLabels[i].setTextColor(color);
        }
    }

    // ---------- Mode / sheet state ----------

    private void cycleMode() {
        if (mapLayer.equals("night")) mapLayer = "day";
        else if (mapLayer.equals("day")) mapLayer = "satellite";
        else mapLayer = "night";
        prefs.edit().putString("map_layer_v3", mapLayer).apply();
        refreshModeButton();
        if (mapReady && webView != null) {
            webView.evaluateJavascript(
                    "if(window.setLayer){setLayer('" + mapLayer + "');}", null);
        }
    }

    private void refreshModeButton() {
        if (modeButton == null) return;
        modeButton.setText(mapLayer.equals("night") ? "Night"
                : mapLayer.equals("day") ? "Day" : "Satellite");
    }

    private void refreshSheet() {
        if (sheetTitle == null) return;
        boolean live = MockService.running;
        sheetTitle.setText(live ? "Fake location is ON"
                : pinPlaced ? "Pin placed" : "Where to?");
        if (statusOverride == null) {
            if (!pinPlaced) {
                sheetSub.setText("Search or tap the map to choose a spot");
            } else if (currentPlaceName.isEmpty()) {
                sheetSub.setText(format4(currentLat) + ", " + format4(currentLng));
            } else {
                sheetSub.setText(currentPlaceName + " · "
                        + format4(currentLat) + ", " + format4(currentLng));
            }
        }
        startButton.setText(live ? "Stop" : "Start");
        startButton.setCompoundDrawablesWithIntrinsicBounds(
                new IconDrawable(live ? IconView.STOP : IconView.PLAY,
                        live ? Color.WHITE : pinPlaced ? ON_GREEN : MUTED,
                        dp(20)), null, null, null);
        startButton.setCompoundDrawablePadding(dp(8));
        if (live) {
            startButton.setBackground(roundedBg(STOP_RED, 27));
            startButton.setTextColor(Color.WHITE);
        } else if (pinPlaced) {
            startButton.setBackground(roundedBg(GREEN, 27));
            startButton.setTextColor(ON_GREEN);
        } else {
            startButton.setBackground(roundedBg(DISABLED_BG, 27));
            startButton.setTextColor(MUTED);
        }
        startButton.setContentDescription(live ? "Stop mock" : "Start mock");
        if (dashedPill != null) {
            dashedPill.setVisibility(pinPlaced ? View.GONE : View.VISIBLE);
        }
        refreshNav();
    }

    private void setStatus(String text, boolean sticky) {
        statusOverride = text;
        if (sheetSub != null) sheetSub.setText(text);
        if (statusRevert != null) handler.removeCallbacks(statusRevert);
        if (!sticky) {
            statusRevert = () -> {
                statusOverride = null;
                refreshSheet();
            };
            handler.postDelayed(statusRevert, 4500);
        }
    }

    private void clearStatus() {
        statusOverride = null;
        if (statusRevert != null) handler.removeCallbacks(statusRevert);
    }

    private void updateStatus() {
        if (MockService.lastError != null) {
            setStatus(MockService.lastError, true);
        } else {
            clearStatus();
        }
        refreshSheet();
    }

    // ---------- Joystick ----------

    private View buildJoystick() {
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setGravity(Gravity.CENTER_HORIZONTAL);
        pad.setLayoutParams(matchWrap(6));
        LinearLayout rowTop = padRow();
        rowTop.addView(spacer());
        rowTop.addView(directionButton(IconView.CHEVRON_UP, 1, 0));
        rowTop.addView(spacer());
        pad.addView(rowTop);
        LinearLayout rowMid = padRow();
        rowMid.addView(directionButton(IconView.CHEVRON_LEFT, 0, -1));
        FrameLayout centre = new FrameLayout(this);
        centre.setBackground(borderedBg(PANEL_INPUT, 16, BORDER));
        IconView centreIcon = new IconView(this, IconView.COMPASS, GREEN);
        FrameLayout.LayoutParams centreIconParams =
                new FrameLayout.LayoutParams(dp(28), dp(28));
        centreIconParams.gravity = Gravity.CENTER;
        centre.addView(centreIcon, centreIconParams);
        centre.setLayoutParams(padCellParams());
        rowMid.addView(centre);
        rowMid.addView(directionButton(IconView.CHEVRON_RIGHT, 0, 1));
        pad.addView(rowMid);
        LinearLayout rowBottom = padRow();
        rowBottom.addView(spacer());
        rowBottom.addView(directionButton(IconView.CHEVRON_DOWN, -1, 0));
        rowBottom.addView(spacer());
        pad.addView(rowBottom);
        return pad;
    }

    private LinearLayout padRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        return row;
    }

    private LinearLayout.LayoutParams padCellParams() {
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(dp(52), dp(48));
        params.leftMargin = dp(3);
        params.rightMargin = dp(3);
        params.topMargin = dp(3);
        params.bottomMargin = dp(3);
        return params;
    }

    private View spacer() {
        View view = new View(this);
        view.setLayoutParams(padCellParams());
        return view;
    }

    private FrameLayout directionButton(int iconType, final int latDir,
                                        final int lngDir) {
        FrameLayout button = new FrameLayout(this);
        button.setBackground(borderedBg(PANEL_INPUT, 16, BORDER));
        IconView icon = new IconView(this, iconType, MUTED);
        FrameLayout.LayoutParams iconParams =
                new FrameLayout.LayoutParams(dp(28), dp(28));
        iconParams.gravity = Gravity.CENTER;
        button.addView(icon, iconParams);
        button.setLayoutParams(padCellParams());
        button.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start();
                startMoving(latDir, lngDir);
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(200)
                        .setInterpolator(EASE_OUT).start();
                stopMoving();
                return true;
            }
            return false;
        });
        return button;
    }

    private void startMoving(final int latDir, final int lngDir) {
        if (!pinPlaced) {
            setStatus("Place a pin first, then use the pad to walk.", false);
            return;
        }
        stopMoving();
        moveRunnable = new Runnable() {
            @Override
            public void run() {
                double stepMetres = WALK_SPEED_MPS * 0.2;
                double latStep = (stepMetres / 111320.0) * latDir;
                double lngStep = (stepMetres
                        / (111320.0 * Math.cos(Math.toRadians(currentLat))))
                        * lngDir;
                currentLat += latStep;
                currentLng += lngStep;
                syncInputs();
                saveLocation();
                movePin(currentLat, currentLng, 0);
                clearStatus();
                refreshSheet();
                if (MockService.running) sendUpdate();
                handler.postDelayed(this, 200);
            }
        };
        handler.post(moveRunnable);
    }

    private void stopMoving() {
        if (moveRunnable != null) {
            handler.removeCallbacks(moveRunnable);
            moveRunnable = null;
        }
    }

    // ---------- Favourite ----------

    private void refreshFavText() {
        if (favText == null) return;
        String favLat = prefs.getString("fav_lat", null);
        String favLng = prefs.getString("fav_lng", null);
        if (favLat == null || favLng == null) {
            favText.setText("No favourite yet. Place a pin, then save it here.");
        } else {
            try {
                favText.setText("Saved favourite: "
                        + format4(Double.parseDouble(favLat)) + ", "
                        + format4(Double.parseDouble(favLng)));
            } catch (Exception e) {
                favText.setText("Saved favourite is ready.");
            }
        }
    }

    private void saveFavourite() {
        if (!pinPlaced) {
            setStatus("Place a pin first: tap the map or search a place.", false);
            return;
        }
        prefs.edit()
                .putString("fav_lat", String.valueOf(currentLat))
                .putString("fav_lng", String.valueOf(currentLng))
                .apply();
        refreshFavText();
        setStatus("Favourite saved.", false);
    }

    private void goFavourite() {
        String favLat = prefs.getString("fav_lat", null);
        String favLng = prefs.getString("fav_lng", null);
        if (favLat == null || favLng == null) {
            setStatus("No favourite yet. Place a pin, then save it.", false);
            return;
        }
        try {
            currentPlaceName = "Favourite";
            placePin(Double.parseDouble(favLat),
                    Double.parseDouble(favLng), 13);
            selectTab(TAB_MAP);
        } catch (Exception e) {
            setStatus("Favourite could not be read. Save it again.", false);
        }
    }

    // ---------- Mock control ----------

    private void toggleMock() {
        if (MockService.running) stopMocking();
        else startMocking();
    }

    private void startMocking() {
        if (!pinPlaced) {
            setStatus("Tap the map, search a place, or enter coordinates first.",
                    false);
            return;
        }
        saveLocation();
        updateAccuracyCircle();
        MockService.lastError = null;
        Intent intent = serviceIntent(MockService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        setStatus("Starting at " + format4(currentLat) + ", "
                + format4(currentLng) + "…", true);
        handler.postDelayed(this::updateStatus, 700);
        handler.postDelayed(this::updateStatus, 1600);
    }

    private void stopMocking() {
        stopMoving();
        startService(serviceIntent(MockService.ACTION_STOP));
        handler.postDelayed(this::updateStatus, 500);
        setStatus("Mock stopped. Real GPS is back.", false);
    }

    private void sendUpdate() {
        startService(serviceIntent(MockService.ACTION_UPDATE));
    }

    private Intent serviceIntent(String action) {
        Intent intent = new Intent(this, MockService.class);
        intent.setAction(action);
        intent.putExtra(MockService.EXTRA_LAT, currentLat);
        intent.putExtra(MockService.EXTRA_LNG, currentLng);
        intent.putExtra(MockService.EXTRA_ACCURACY, readAccuracy());
        return intent;
    }

    // ---------- Pin / map bridge ----------

    private void placePin(double lat, double lng, int zoom) {
        currentLat = lat;
        currentLng = lng;
        pinPlaced = true;
        clearStatus();
        syncInputs();
        saveLocation();
        movePin(lat, lng, zoom);
        refreshSheet();
        if (MockService.running) sendUpdate();
    }

    private void dropPinAtMapCentre() {
        if (!mapReady || webView == null) {
            setStatus("Map is still loading — tap the map in a moment.", false);
            return;
        }
        webView.evaluateJavascript(
                "window.getCenter ? getCenter() : ''", value -> {
                    try {
                        String clean = value == null ? ""
                                : value.replace("\"", "").trim();
                        String[] parts = clean.split(",");
                        double lat = Double.parseDouble(parts[0].trim());
                        double lng = Double.parseDouble(parts[1].trim());
                        currentPlaceName = "";
                        placePin(lat, lng, 0);
                    } catch (Exception e) {
                        setStatus("Tap anywhere on the map to drop your pin.",
                                false);
                    }
                });
    }

    private class MapBridge {
        @JavascriptInterface
        public void onMapTap(final double lat, final double lng) {
            handler.post(() -> {
                currentPlaceName = "";
                placePin(lat, lng, 0);
            });
        }

        @JavascriptInterface
        public void onLayerChange(final String layer) {
            handler.post(() -> {
                if (layer != null && !layer.equals(mapLayer)) {
                    mapLayer = layer;
                    prefs.edit().putString("map_layer_v3", mapLayer).apply();
                    refreshModeButton();
                }
            });
        }
    }

    private void movePin(double lat, double lng, int zoom) {
        if (!mapReady || webView == null) return;
        webView.evaluateJavascript(
                "if(window.setPin){setPin(" + lat + "," + lng + "," + zoom + ");}",
                null);
    }

    private void updateAccuracyCircle() {
        if (!mapReady || webView == null) return;
        webView.evaluateJavascript(
                "if(window.setAccuracy){setAccuracy(" + readAccuracy() + ");}",
                null);
    }

    private String format(double value) {
        return String.format(Locale.US, "%.6f", value);
    }

    private String format4(double value) {
        return String.format(Locale.US, "%.4f", value);
    }

    private void syncInputs() {
        if (latInput != null) latInput.setText(format(currentLat));
        if (lngInput != null) lngInput.setText(format(currentLng));
    }

    private boolean readInputs() {
        try {
            double lat = Double.parseDouble(latInput.getText().toString().trim());
            double lng = Double.parseDouble(lngInput.getText().toString().trim());
            if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
                setStatus("Latitude must be -90 to 90, longitude -180 to 180.",
                        false);
                return false;
            }
            currentLat = lat;
            currentLng = lng;
            return true;
        } catch (Exception e) {
            setStatus("Enter valid latitude and longitude numbers.", false);
            return false;
        }
    }

    private float readAccuracy() {
        try {
            float value = Float.parseFloat(
                    accuracyInput.getText().toString().trim());
            if (value < 1f) value = 1f;
            if (value > 1000f) value = 1000f;
            prefs.edit().putString("accuracy",
                    String.valueOf((int) value)).apply();
            return value;
        } catch (Exception e) {
            try {
                return Float.parseFloat(prefs.getString("accuracy", "5"));
            } catch (Exception ignored) {
                return 5f;
            }
        }
    }

    private void saveLocation() {
        prefs.edit()
                .putString("lat", String.valueOf(currentLat))
                .putString("lng", String.valueOf(currentLng))
                .apply();
    }

    // ---------- Search ----------

    private void searchPlace() {
        final String query = searchInput.getText().toString().trim();
        if (query.isEmpty()) {
            setStatus("Type a place name or coordinates first.", false);
            return;
        }
        // Coordinates typed straight into search: "lat, lng".
        Matcher coord = Pattern.compile(
                "^(-?\\d+(?:\\.\\d+)?)\\s*[, ]\\s*(-?\\d+(?:\\.\\d+)?)$")
                .matcher(query);
        if (coord.matches()) {
            try {
                double lat = Double.parseDouble(coord.group(1));
                double lng = Double.parseDouble(coord.group(2));
                if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
                    setStatus("Latitude must be -90 to 90, "
                            + "longitude -180 to 180.", false);
                    return;
                }
                currentPlaceName = "";
                placePin(lat, lng, 13);
                selectTab(TAB_MAP);
                return;
            } catch (Exception ignored) {
            }
        }
        setStatus("Searching for " + query + "…", true);
        new Thread(() -> {
            try {
                String encoded = URLEncoder.encode(query, "UTF-8");
                URL url = new URL("https://nominatim.openstreetmap.org/search"
                        + "?format=json&limit=1&q=" + encoded);
                HttpURLConnection connection =
                        (HttpURLConnection) url.openConnection();
                connection.setRequestProperty("User-Agent",
                        "TeleportMockLocation/3.0 (Android)");
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(10000);
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(connection.getInputStream(), "UTF-8"));
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
                reader.close();
                String json = body.toString();
                Matcher latMatcher = Pattern.compile(
                        "\"lat\":\"([-0-9.]+)\"").matcher(json);
                Matcher lngMatcher = Pattern.compile(
                        "\"lon\":\"([-0-9.]+)\"").matcher(json);
                Matcher nameMatcher = Pattern.compile(
                        "\"display_name\":\"([^\"]+)\"").matcher(json);
                if (latMatcher.find() && lngMatcher.find()) {
                    final double lat = Double.parseDouble(latMatcher.group(1));
                    final double lng = Double.parseDouble(lngMatcher.group(1));
                    final String name = nameMatcher.find()
                            ? nameMatcher.group(1) : query;
                    handler.post(() -> {
                        currentPlaceName = name.split(",")[0].trim();
                        placePin(lat, lng, 13);
                        selectTab(TAB_MAP);
                    });
                } else {
                    handler.post(() -> setStatus(
                            "Place not found. Try another place name.", false));
                }
            } catch (Exception e) {
                handler.post(() -> setStatus(
                        "Search failed. Check internet and try again.", false));
            }
        }).start();
    }

    // ---------- Current (real) location ----------

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CURRENT_LOCATION
                && requestCode != REQ_PERMISSIONS) return;
        if (hasLocationPermission()) {
            if (initialLocatePending) {
                // First open: locate as soon as permission is granted
                // (waits for the map if it has not loaded yet).
                maybeInitialLocate();
            } else if (requestCode == REQ_CURRENT_LOCATION) {
                goToCurrentLocation(pendingPlacePinAtCurrent);
            }
        } else if (initialLocatePending
                || requestCode == REQ_CURRENT_LOCATION) {
            initialLocatePending = false;
            pendingPlacePinAtCurrent = false;
            setStatus("Location permission denied, so the map can't show "
                    + "where you are. Allow it in Settings > Apps > "
                    + "Teleport > Permissions, or tap the target button.",
                    false);
        }
    }

    /**
     * First thing on a fresh app open: centre on the user's real location
     * (green dot + accuracy, zoom ~15) without placing a mock pin.
     * Waits for both the map page and location permission; if a mock is
     * already running, shows the mock pin instead. Denied permission /
     * GPS off leaves the region view with a friendly status.
     */
    private void maybeInitialLocate() {
        if (!initialLocatePending || !mapReady) return;
        if (MockService.running) {
            initialLocatePending = false;
            if (pinPlaced) movePin(currentLat, currentLng, 15);
            setStatus("Mock is running — showing your fake location. "
                    + "Stop it to see your real location.", false);
            return;
        }
        if (!hasLocationPermission()) return; // permission result will retry
        initialLocatePending = false;
        goToCurrentLocation(false);
    }

    private void stopLocating() {
        locating = false;
        if (locationTimeout != null) {
            handler.removeCallbacks(locationTimeout);
            locationTimeout = null;
        }
        if (realLocationListener != null) {
            try {
                LocationManager lm =
                        (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) lm.removeUpdates(realLocationListener);
            } catch (Exception ignored) {
            }
            realLocationListener = null;
        }
        if (currentLocationButton != null) currentLocationButton.setAlpha(1f);
    }

    private void goToCurrentLocation(final boolean placePinThere) {
        if (locating) {
            pendingPlacePinAtCurrent = placePinThere;
            setStatus("Finding your location…", true);
            return;
        }
        if (!hasLocationPermission()) {
            pendingPlacePinAtCurrent = placePinThere;
            setStatus("Allow location permission to show your current location.",
                    false);
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION},
                    REQ_CURRENT_LOCATION);
            return;
        }
        final LocationManager lm =
                (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            setStatus("Location is not available on this device.", false);
            return;
        }
        String[] providers = Build.VERSION.SDK_INT >= 31
                ? new String[]{LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER,
                        LocationManager.FUSED_PROVIDER}
                : new String[]{LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER};
        boolean anyEnabled = false;
        Location bestLastKnown = null;
        try {
            for (String provider : providers) {
                if (lm.isProviderEnabled(provider)) anyEnabled = true;
                Location last = lm.getLastKnownLocation(provider);
                if (last != null && (bestLastKnown == null
                        || last.getTime() > bestLastKnown.getTime())) {
                    bestLastKnown = last;
                }
            }
        } catch (SecurityException e) {
            setStatus("Location permission denied. Allow it in Settings > Apps > "
                    + "Teleport > Permissions.", false);
            return;
        }
        if (!anyEnabled) {
            setStatus("Turn on device Location (GPS) in Settings, then tap "
                    + "the target button again.", false);
            return;
        }
        long ageMs = bestLastKnown == null ? Long.MAX_VALUE
                : System.currentTimeMillis() - bestLastKnown.getTime();
        if (bestLastKnown != null && ageMs <= FRESH_LOCATION_MS) {
            showRealLocation(bestLastKnown, placePinThere, false);
            return;
        }
        final boolean[] shown = {false};
        if (bestLastKnown != null) {
            shown[0] = true;
            showRealLocation(bestLastKnown, placePinThere, true);
        } else {
            setStatus("Finding your location…", true);
        }
        locating = true;
        pendingPlacePinAtCurrent = placePinThere;
        if (currentLocationButton != null) currentLocationButton.setAlpha(0.55f);
        realLocationListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                boolean placePin = pendingPlacePinAtCurrent;
                stopLocating();
                showRealLocation(location, placePin, false);
            }

            @Override public void onStatusChanged(String p, int s, Bundle e) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        try {
            for (String provider : providers) {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, 0, 0,
                            realLocationListener, Looper.getMainLooper());
                }
            }
        } catch (SecurityException e) {
            stopLocating();
            setStatus("Location permission denied. Allow it in Settings > Apps > "
                    + "Teleport > Permissions.", false);
            return;
        }
        locationTimeout = () -> {
            stopLocating();
            if (!shown[0]) {
                setStatus("Couldn't get your location. Check GPS is on, "
                        + "try outdoors, then tap the target button again.",
                        false);
            }
        };
        handler.postDelayed(locationTimeout, LOCATION_TIMEOUT_MS);
    }

    private void showRealLocation(Location location, boolean placePinThere,
                                  boolean stale) {
        double lat = location.getLatitude();
        double lng = location.getLongitude();
        float accuracy = location.hasAccuracy() ? location.getAccuracy() : 30f;
        if (accuracy < 8f) accuracy = 8f;
        if (accuracy > 1000f) accuracy = 1000f;
        if (mapReady && webView != null) {
            webView.evaluateJavascript(
                    "if(window.showCurrentLocation){showCurrentLocation("
                            + lat + "," + lng + "," + accuracy + ",15.5);}",
                    null);
        }
        boolean mocked = MockService.running || location.isFromMockProvider();
        String accuracyNote = " (±" + Math.round(accuracy) + " m)";
        if (placePinThere) {
            currentPlaceName = "Current location";
            placePin(lat, lng, 0);
            setStatus((MockService.running
                    ? "Pin moved to your current location — mock updated"
                    : "Pin placed at your current location. Tap Start")
                    + accuracyNote + ".", false);
        } else {
            setStatus((stale ? "Last known location" : "You're here")
                    + accuracyNote
                    + ". Long-press the target button to place the pin here."
                    + (mocked ? " Note: mock is running, so this may show "
                            + "the mocked location, not real GPS." : ""),
                    false);
        }
        refreshSheet();
    }

    private void requestNeededPermissions() {
        java.util.List<String> needed = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }
}
