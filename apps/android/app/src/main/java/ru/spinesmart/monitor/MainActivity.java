package ru.spinesmart.monitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfff3f5ef, WHITE = 0xfffffefa, INK = 0xff172d25;
    private static final int PINE = 0xff173d32, MINT = 0xffd9f2ae, MUTED = 0xff50655a;
    private static final int SOFT = 0xffe6ede1, LINE = 0xffd9e3d7;
    private static final Locale RU = new Locale("ru", "RU");
    private TextView device, connection, angle, pose, calibration, feedback, applied, motorSummary;
    private Button connect, capture, save, pair;
    private Switch motor, phone;
    private PostureDial dial;
    private Stepper degrees, delay;
    private PostureProfile profile;
    private boolean running, starting, busy, supported, keyed, motorSupported, dirty, awaitingSettings;
    private int motorState = -1;
    private String state = "";
    private String message = "";
    private float reading = Float.NaN;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent data) {
            acceptingUpdate(data);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setContentView(buildScreen());
        phone.setChecked(prefs().getBoolean("vibration", true));
        phone.setOnCheckedChangeListener((button, checked) -> prefs().edit().putBoolean("vibration", checked).apply());
        if (saved != null && saved.getBoolean("draft") && DeviceSelection.get(this).equals(saved.getString("draftDevice"))) {
            degrees.set(saved.getInt("degrees"));
            delay.set(saved.getInt("delay"));
            dirty = true;
        }
        loadKey();
        update();
    }

    private View buildScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAPER);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(12), dp(20), dp(24));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));

        LinearLayout header = row();
        TextView title = label("Spine Smart", 28, INK, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button chooser = button("Устройство", SOFT, INK);
        chooser.setOnClickListener(v -> chooseDevice());
        header.addView(chooser);
        add(page, header, 0);

        LinearLayout hero = card(PINE);
        connection = label("", 13, MINT, true);
        hero.addView(connection);
        LinearLayout measure = row();
        LinearLayout readout = column();
        readout.addView(label("Отклонение", 15, 0xffb7d0c3, false));
        angle = label("—", 48, WHITE, true);
        readout.addView(angle);
        pose = label("Подключите устройство", 14, WHITE, true);
        readout.addView(pose);
        measure.addView(readout, new LinearLayout.LayoutParams(0, -2, 1));
        dial = new PostureDial(this);
        measure.addView(dial, new LinearLayout.LayoutParams(dp(104), dp(92)));
        add(hero, measure, 12);
        device = label(DeviceSelection.get(this), 13, 0xffb7d0c3, false);
        add(hero, device, 12);
        connect = button("Подключить Bluetooth", MINT, INK);
        connect.setOnClickListener(v -> {
            if (running || starting) disconnect();
            else startByUser();
        });
        add(hero, connect, 12);
        add(page, hero, 12);

        LinearLayout reference = card(WHITE);
        reference.addView(label("Исходная поза", 21, INK, true));
        reference.addView(label("Закрепите датчик, выпрямитесь и постойте спокойно 3 секунды после нажатия.", 14, MUTED, false));
        calibration = label("", 14, PINE, true);
        add(reference, calibration, 9);
        capture = button("Запомнить позу", SOFT, PINE);
        capture.setOnClickListener(v -> control(3, 0, 0));
        add(reference, capture, 10);
        add(page, reference, 12);

        LinearLayout config = card(WHITE);
        config.addView(label("Напоминания", 21, INK, true));
        degrees = new Stepper("Допуск наклона", "°", 5, 45, 15);
        delay = new Stepper("Задержка", "с", 2, 60, 10);
        add(config, degrees.view, 8);
        add(config, delay.view, 6);
        applied = label("", 13, MUTED, false);
        add(config, applied, 9);
        save = button("Сохранить параметры", PINE, WHITE);
        save.setOnClickListener(v -> control(4, degrees.value, delay.value));
        add(config, save, 8);
        feedback = label("", 14, PINE, true);
        add(config, feedback, 8);
        add(config, new View(this), 8, 1, LINE);
        motor = new Switch(this);
        motor.setText("Мотор устройства");
        styleSwitch(motor);
        motor.setOnClickListener(v -> {
            boolean enable = motor.isChecked();
            motor.setChecked(motorState == 2);
            control(enable ? 1 : 2, 0, 0);
        });
        add(config, motor, 3);
        motorSummary = label("", 13, MUTED, false);
        config.addView(motorSummary);
        pair = button("Ввести код привязки", SOFT, PINE);
        pair.setOnClickListener(v -> pairDevice());
        add(config, pair, 5);
        phone = new Switch(this);
        phone.setText("Вибрация телефона");
        styleSwitch(phone);
        add(config, phone, 4);
        config.addView(label("После 3 секунд наклона появится уведомление. Оно исчезнет, когда вы выпрямитесь.", 13, MUTED, false));
        add(page, config, 12);
        return scroll;
    }

    private void acceptingUpdate(Intent data) {
        running = MonitorService.active;
        starting = false;
        String link = data.getStringExtra("connection");
        connection.setText(link == null ? "" : link);
        reading = data.getFloatExtra("angle", Float.NaN);
        String deviceState = data.getStringExtra("state");
        state = deviceState == null ? "" : deviceState;
        motorState = data.getIntExtra("motorState", -1);
        motorSupported = data.getBooleanExtra("motorSupported", false);
        supported = data.getBooleanExtra("profileSupported", false);
        busy = data.getBooleanExtra("motorBusy", false);
        String feedbackText = data.getStringExtra("motorMessage");
        message = feedbackText == null ? "" : feedbackText;
        profile = PostureProfile.decode(data.getByteArrayExtra("profile"));
        if (awaitingSettings && !busy) {
            awaitingSettings = false;
            if (profile != null && profile.tenths == degrees.value * 10 && profile.holdMs == delay.value * 1000)
                dirty = false;
        }
        if (profile != null && !dirty) {
            degrees.set(Math.round(profile.tenths / 10f));
            delay.set(Math.round(profile.holdMs / 1000f));
            dirty = false;
        }
        update();
    }

    private void update() {
        boolean ready = keyed && (motorState == 1 || motorState == 2);
        boolean calibrating = profile != null && profile.calibration == PostureProfile.CALIBRATING;
        boolean controlsReady = ready && profile != null && !calibrating && !busy;
        connect.setText(running || starting ? "Отключить" : "Подключить Bluetooth");
        device.setText(DeviceSelection.get(this));
        if (!running && !starting && connection.length() == 0) connection.setText("Bluetooth отключён");
        angle.setText(Float.isFinite(reading) ? String.format(RU, "%.1f°", reading) : "—");
        boolean beyond = Float.isFinite(reading) && profile != null && reading >= profile.tenths / 10f;
        dial.show(reading, profile == null ? 15f : profile.tenths / 10f, beyond);
        if (calibrating) pose.setText("Фиксирую исходную позу");
        else if (state.equals("WAIT_SENSOR")) pose.setText("Датчик недоступен");
        else if (state.equals("NEED_CALIBRATION")) pose.setText("Запомните исходную позу");
        else if (Float.isFinite(reading)) pose.setText(state.equals("MOVING") ? "Движение" :
                profile == null ? "Угол относительно позы ESP" : beyond ? "Выше допуска" : "В пределах допуска");
        else pose.setText(running || starting ? "Жду показания" : "Подключите устройство");

        calibration.setText(calibrationText());
        capture.setEnabled(controlsReady && !state.equals("WAIT_SENSOR"));
        capture.setText(calibrating ? "Стойте спокойно…" : "Запомнить позу");
        degrees.enable(profile != null && !busy && !calibrating);
        delay.enable(profile != null && !busy && !calibrating);
        save.setEnabled(controlsReady && dirty);
        if (profile != null) {
            applied.setText(String.format(RU, "%s · %.1f° и %s с", dirty ? "На устройстве сейчас" : "На устройстве",
                    profile.tenths / 10f, trimSeconds(profile.holdMs)));
        } else applied.setText(running && motorSupported && !supported ? "Для настройки нужна прошивка ESP 0.3.0" :
                "Подключитесь, чтобы загрузить параметры");
        feedback.setText(message);
        feedback.setVisibility(message.isEmpty() || (dirty && !busy && message.equals("Параметры сохранены на устройстве"))
                ? View.GONE : View.VISIBLE);
        motor.setChecked(motorState == 2);
        motor.setEnabled(ready && !busy && (!calibrating || motorState == 2));
        if (!keyed) motorSummary.setText("Для изменения настроек введите код устройства.");
        else if (ready) motorSummary.setText(motorState == 2 ? "Вибрация на устройстве включена" : "Вибрация на устройстве выключена");
        else motorSummary.setText("Подключитесь для управления мотором.");
        pair.setVisibility(!keyed ? View.VISIBLE : View.GONE);
        motorSummary.setOnClickListener(keyed ? v -> pairDevice() : null);
    }

    private String calibrationText() {
        if (profile == null) return motorSupported && !supported ? "Обновите прошивку для настройки позы с телефона" : "Настройка станет доступна после подключения";
        switch (profile.calibration) {
            case PostureProfile.SAVED: return "Поза сохранена · 0°";
            case PostureProfile.CALIBRATING: return "Сохраняю положение…";
            case PostureProfile.UNSTABLE: return "Не удалось поймать неподвижную позу. Повторите.";
            case PostureProfile.STORAGE_ERROR: return "Плата не смогла сохранить позу.";
            case PostureProfile.SENSOR_LOST: return "Датчик отключился во время калибровки.";
            default: return keyed ? "Исходная поза пока не задана" : "Сначала введите код привязки устройства";
        }
    }

    private String trimSeconds(int millis) {
        return millis % 1000 == 0 ? Integer.toString(millis / 1000) : String.format(RU, "%.3f", millis / 1000f).replaceFirst("0+$", "");
    }

    private void control(int operation, int angleValue, int delayValue) {
        if (!running || busy || !keyed || (operation >= 3 && profile == null)) return;
        busy = true;
        awaitingSettings = operation == 4;
        message = "Жду подтверждения платы…";
        update();
        startService(new Intent(this, MonitorService.class).setAction(MonitorService.CONTROL)
                .putExtra("operation", operation).putExtra("degrees", angleValue).putExtra("seconds", delayValue));
    }

    private void disconnect() {
        stopService(new Intent(this, MonitorService.class));
        running = starting = busy = supported = motorSupported = awaitingSettings = false;
        profile = null;
        reading = Float.NaN;
        motorState = -1;
        state = message = "";
        connection.setText("Bluetooth отключён");
        update();
    }

    private void loadKey() {
        try { keyed = MotorKey.get(DeviceSelection.get(this)) != null; }
        catch (Exception e) { keyed = false; }
    }

    private void chooseDevice() {
        String previous = DeviceSelection.get(this);
        EditText name = field(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name.setText(previous.substring("SpineSmart-".length()));
        name.selectAll();
        LinearLayout content = column();
        content.setPadding(dp(24), dp(8), dp(24), 0);
        content.addView(label("Введите четыре символа после SpineSmart- в имени Bluetooth.", 15, MUTED, false));
        content.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Устройство Spine Smart")
                .setView(content).setNegativeButton("Отмена", null).setPositiveButton("Выбрать", null)
                .setNeutralButton("Код привязки", (d, w) -> pairDevice()).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String selected = DeviceSelection.normalize(name.getText().toString());
            if (selected == null) { name.setError("Нужны четыре цифры или буквы A–F"); return; }
            if (!previous.equals(selected)) {
                disconnect();
                dirty = false;
                DeviceSelection.save(this, selected);
                degrees.set(15);
                delay.set(10);
                loadKey();
                update();
            }
            dialog.dismiss();
        });
    }

    private void pairDevice() {
        EditText code = field(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout content = column();
        content.setPadding(dp(24), dp(8), dp(24), 0);
        content.addView(label("Вставьте код из 64 символов, полученный от платы по USB.", 15, MUTED, false));
        content.addView(code);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Код привязки").setView(content)
                .setNegativeButton("Отмена", null).setPositiveButton("Сохранить", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                MotorKey.save(DeviceSelection.get(this), code.getText().toString().trim());
                keyed = true;
                message = "";
                update();
                dialog.dismiss();
            } catch (IllegalArgumentException e) { code.setError("Нужны 64 цифры или буквы A–F"); }
              catch (Exception e) { code.setError("Android не сохранил код"); }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(receiver, new IntentFilter(MonitorService.UPDATE), Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, new IntentFilter(MonitorService.UPDATE));
        running = MonitorService.active;
        if (running) startService(new Intent(this, MonitorService.class));
        else if (!starting) disconnect();
        update();
    }

    @Override protected void onStop() {
        unregisterReceiver(receiver);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("draft", dirty);
        out.putString("draftDevice", DeviceSelection.get(this));
        out.putInt("degrees", degrees.value);
        out.putInt("delay", delay.value);
    }

    private void startByUser() {
        ArrayList<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            addPermission(needed, Manifest.permission.BLUETOOTH_SCAN);
            addPermission(needed, Manifest.permission.BLUETOOTH_CONNECT);
        } else addPermission(needed, Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) addPermission(needed, Manifest.permission.POST_NOTIFICATIONS);
        if (needed.isEmpty()) launch();
        else requestPermissions(needed.toArray(new String[0]), 7);
    }

    private void addPermission(ArrayList<String> permissions, String permission) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) permissions.add(permission);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != 7) return;
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            addPermission(missing, Manifest.permission.BLUETOOTH_SCAN);
            addPermission(missing, Manifest.permission.BLUETOOTH_CONNECT);
        } else addPermission(missing, Manifest.permission.ACCESS_FINE_LOCATION);
        if (!missing.isEmpty()) connection.setText("Разрешите Bluetooth для подключения");
        else {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED)
                Toast.makeText(this, "Включите уведомления в настройках Android", Toast.LENGTH_LONG).show();
            launch();
        }
    }

    private void launch() {
        try {
            startForegroundService(new Intent(this, MonitorService.class));
            starting = true;
            connection.setText("Запускаю Bluetooth…");
            update();
        } catch (RuntimeException e) { connection.setText("Не удалось запустить Bluetooth"); }
    }

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }
    private LinearLayout card(int fill) {
        LinearLayout layout = column();
        layout.setPadding(dp(16), dp(14), dp(16), dp(14));
        layout.setBackground(round(fill, 22, fill == WHITE ? LINE : fill));
        return layout;
    }
    private void add(LinearLayout parent, View child, int top) { add(parent, child, top, -2, Color.TRANSPARENT); }
    private void add(LinearLayout parent, View child, int top, int height, int fill) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height < 0 ? height : dp(height));
        p.topMargin = dp(top);
        if (fill != Color.TRANSPARENT) child.setBackgroundColor(fill);
        parent.addView(child, p);
    }
    private TextView label(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return text;
    }
    private GradientDrawable round(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), stroke);
        return shape;
    }
    private Button button(String text, int fill, int ink) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setPadding(dp(12), dp(5), dp(12), dp(5));
        int[][] states = {{android.R.attr.state_enabled}, {}};
        b.setTextColor(new ColorStateList(states, new int[] {ink, 0xff64746c}));
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(states[0], round(fill, 14, fill));
        background.addState(states[1], round(SOFT, 14, SOFT));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x26193d32), background, null));
        b.setStateListAnimator(null);
        return b;
    }
    private void styleSwitch(Switch view) {
        view.setTextSize(15);
        view.setTextColor(INK);
        view.setMinHeight(dp(48));
        view.setShowText(false);
    }
    private EditText field(int type) {
        EditText edit = new EditText(this);
        edit.setInputType(type);
        edit.setSingleLine(true);
        return edit;
    }

    private final class Stepper {
        final LinearLayout view;
        final Button minus, number, plus;
        final String title, unit;
        final int min, max;
        int value;
        boolean enabled;

        Stepper(String title, String unit, int min, int max, int initial) {
            this.title = title;
            this.unit = unit;
            this.min = min;
            this.max = max;
            view = row();
            view.addView(label(title, 15, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
            minus = button("−", SOFT, PINE);
            number = button("", WHITE, PINE);
            plus = button("+", SOFT, PINE);
            view.addView(minus, new LinearLayout.LayoutParams(dp(48), -2));
            view.addView(number, new LinearLayout.LayoutParams(dp(62), -2));
            view.addView(plus, new LinearLayout.LayoutParams(dp(48), -2));
            minus.setContentDescription(title + ": уменьшить");
            plus.setContentDescription(title + ": увеличить");
            minus.setOnClickListener(v -> edit(value - 1));
            plus.setOnClickListener(v -> edit(value + 1));
            number.setOnClickListener(v -> showInput());
            set(initial);
        }

        void set(int newValue) {
            value = Math.max(min, Math.min(max, newValue));
            number.setText(value + (unit.equals("°") ? unit : " " + unit));
            number.setContentDescription(title + ", " + number.getText() + ", изменить");
            enable(enabled);
        }

        void enable(boolean canEdit) {
            enabled = canEdit;
            number.setEnabled(enabled);
            minus.setEnabled(enabled && value > min);
            plus.setEnabled(enabled && value < max);
        }

        void edit(int newValue) {
            if (newValue == value) return;
            set(newValue);
            dirty = true;
            message = "";
            update();
        }

        void showInput() {
            EditText input = field(InputType.TYPE_CLASS_NUMBER);
            input.setText(String.valueOf(value));
            input.selectAll();
            LinearLayout content = column();
            content.setPadding(dp(24), dp(6), dp(24), 0);
            content.addView(label("От " + min + " до " + max + " " + unit, 14, MUTED, false));
            content.addView(input);
            AlertDialog dialog = new AlertDialog.Builder(MainActivity.this).setTitle(title).setView(content)
                    .setNegativeButton("Отмена", null).setPositiveButton("Готово", null).create();
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                int next;
                try { next = Integer.parseInt(input.getText().toString()); }
                catch (NumberFormatException e) { next = min - 1; }
                if (next < min || next > max) { input.setError("Укажите число от " + min + " до " + max); return; }
                if (enabled) edit(next);
                dialog.dismiss();
            });
        }
    }
}
