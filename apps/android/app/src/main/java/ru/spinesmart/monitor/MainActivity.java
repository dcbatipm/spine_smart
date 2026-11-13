package ru.spinesmart.monitor;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import java.util.*;

public final class MainActivity extends Activity {
    private TextView connection, reading;
    private EditText seconds, referenceAngle, tolerance;
    private float lastAngle = Float.NaN;
    private long lastAngleTime;
    private CheckBox vibration;
    private Button toggle;
    private boolean registered;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String text = intent.getStringExtra("connection");
            float angle = intent.getFloatExtra("angle", Float.NaN);
            lastAngle = angle; lastAngleTime = SystemClock.elapsedRealtime();
            connection.setText(text == null ? "" : text);
            reading.setText(Float.isNaN(angle) ? "Нет данных" : String.format(Locale.forLanguageTag("ru-RU"), "%.1f°", angle));
            updateButton();
        }
    };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int p = (int)(22 * getResources().getDisplayMetrics().density); box.setPadding(p,p,p,p); box.setBackgroundColor(Color.rgb(247,249,252));
        box.addView(text("Spine Smart", 30));
        connection = text("Мониторинг остановлен", 17); box.addView(connection);
        reading = text("Нет данных", 28); box.addView(reading);
        box.addView(text("Угол в удобном положении, °", 16));
        referenceAngle = new EditText(this); referenceAngle.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL); referenceAngle.setSingleLine(true); referenceAngle.setText(String.format(Locale.US, "%.1f", getSharedPreferences("settings", MODE_PRIVATE).getFloat("reference_angle", 0f))); box.addView(referenceAngle);
        Button useCurrent = new Button(this); useCurrent.setText("Взять текущий угол"); box.addView(useCurrent);
        useCurrent.setOnClickListener(v -> {
            if (!MonitorService.active || Float.isNaN(lastAngle) || Float.isInfinite(lastAngle) || SystemClock.elapsedRealtime() - lastAngleTime > 3500) { Toast.makeText(this, "Нет свежих показаний: сначала подключите устройство", Toast.LENGTH_LONG).show(); return; }
            referenceAngle.setText(String.format(Locale.US, "%.1f", lastAngle));
            Toast.makeText(this, "Нажмите «Сохранить настройки»", Toast.LENGTH_SHORT).show();
        });
        box.addView(text("Допустимое отклонение (люфт), °", 16));
        tolerance = new EditText(this); tolerance.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL); tolerance.setSingleLine(true); tolerance.setText(String.format(Locale.US, "%.1f", getSharedPreferences("settings", MODE_PRIVATE).getFloat("angle_tolerance", 15f))); box.addView(tolerance);
        box.addView(text("Вибрация телефона через N секунд непрерывного наклона", 16));
        seconds = new EditText(this); seconds.setInputType(InputType.TYPE_CLASS_NUMBER); seconds.setSingleLine(true); seconds.setText(String.valueOf(getSharedPreferences("settings", MODE_PRIVATE).getInt("delay", 10))); box.addView(seconds);
        vibration = new CheckBox(this); vibration.setText("Включить вибрацию телефона"); vibration.setChecked(getSharedPreferences("settings", MODE_PRIVATE).getBoolean("vibration", true)); box.addView(vibration);
        Button save = new Button(this); save.setText("Сохранить настройки"); box.addView(save);
        save.setOnClickListener(v -> saveSettings());
        toggle = new Button(this); box.addView(toggle);
        toggle.setOnClickListener(v -> { if (MonitorService.active) { stopService(new Intent(this, MonitorService.class)); lastAngle = Float.NaN; connection.setText("Мониторинг остановлен"); reading.setText("Нет данных"); toggle.setText("Включить мониторинг"); } else if (saveSettings()) startByUser(); });
        box.addView(text("Уведомление появляется через 3 секунды за пределами выбранного диапазона и исчезает при возвращении. Угол берётся из сохранённой калибровки устройства; выбор удобного угла её не меняет. При потере связи положение неизвестно.", 14));
        box.addView(text("Пока мониторинг включён, Android показывает постоянное уведомление. Это вибрация телефона, а не устройства.", 14));
        ScrollView scroll = new ScrollView(this); scroll.addView(box); setContentView(scroll); updateButton();
    }
    private TextView text(String value, int size) { TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setPadding(0,8,0,8); t.setTextColor(Color.rgb(38,53,73)); return t; }
    private void updateButton() { toggle.setText(MonitorService.active ? "Остановить мониторинг" : "Включить мониторинг"); }
    private boolean saveSettings() {
        int n; try { n = Integer.parseInt(seconds.getText().toString()); } catch (NumberFormatException e) { n = 0; }
        if (n < 1 || n > 300) { seconds.setError("Укажите от 1 до 300 секунд"); return false; }
        float ref, range;
        try { ref = Float.parseFloat(referenceAngle.getText().toString().replace(',', '.')); } catch (NumberFormatException e) { ref = Float.NaN; }
        try { range = Float.parseFloat(tolerance.getText().toString().replace(',', '.')); } catch (NumberFormatException e) { range = Float.NaN; }
        if (Float.isNaN(ref) || Float.isInfinite(ref) || ref < 0 || ref > 180) { referenceAngle.setError("Укажите угол от 0 до 180°"); return false; }
        if (Float.isNaN(range) || Float.isInfinite(range) || range < 0.1f || range > 180) { tolerance.setError("Укажите люфт от 0,1 до 180°"); return false; }
        getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("delay", n).putBoolean("vibration", vibration.isChecked()).putFloat("reference_angle", ref).putFloat("angle_tolerance", range).apply();
        Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show(); return true;
    }
    @Override protected void onStart() {
        super.onStart();
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, new IntentFilter(MonitorService.UPDATE), Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, new IntentFilter(MonitorService.UPDATE));
        registered = true; updateButton();
        if (MonitorService.active) startService(new Intent(this, MonitorService.class));
    }
    @Override protected void onStop() { if (registered) { unregisterReceiver(receiver); registered = false; } super.onStop(); }
    private boolean bleGranted() {
        if (Build.VERSION.SDK_INT >= 31) return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private void startByUser() {
        ArrayList<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (!bleGranted()) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!needed.isEmpty()) { requestPermissions(needed.toArray(new String[0]), 7); return; }
        launchMonitor();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 7) { if (bleGranted()) { if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) Toast.makeText(this, "Разрешите уведомления в настройках Android", Toast.LENGTH_LONG).show(); launchMonitor(); } else connection.setText("Разрешите Bluetooth для подключения"); }
    }
    private void launchMonitor() {
        try { startForegroundService(new Intent(this, MonitorService.class)); connection.setText("Запускаю мониторинг…"); toggle.setText("Остановить мониторинг"); }
        catch (Exception e) { connection.setText("Не удалось запустить мониторинг: " + e.getClass().getSimpleName()); }
    }
}
