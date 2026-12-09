package ru.spinesmart.monitor;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.SecretKey;

/** One foreground service owns the BLE connection while the user enables monitoring. */
public final class MonitorService extends Service {
    static boolean active;
    static final String UPDATE = "ru.spinesmart.monitor.UPDATE";
    static final String CONTROL = "ru.spinesmart.monitor.CONTROL";
    private static final UUID SERVICE = UUID.fromString("fa5e0001-3a93-4e9c-a5bc-5350494e4501");
    private static final UUID STATE = UUID.fromString("fa5e0002-3a93-4e9c-a5bc-5350494e4501");
    private static final UUID ANGLE = UUID.fromString("fa5e0003-3a93-4e9c-a5bc-5350494e4501");
    private static final UUID MOTOR_INFO = UUID.fromString("fa5e0010-3a93-4e9c-a5bc-5350494e4501");
    private static final UUID MOTOR_COMMAND = UUID.fromString("fa5e0011-3a93-4e9c-a5bc-5350494e4501");
    private static final UUID PROFILE = UUID.fromString("fa5e0012-3a93-4e9c-a5bc-5350494e4501");
    private static final String MONITOR_CHANNEL = "monitor", ALERT_CHANNEL = "posture";
    private static final int MONITOR_ID = 1, ALERT_ID = 2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PostureTimer timer = new PostureTimer();
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt link;
    private BluetoothGattCharacteristic stateChar, angleChar;
    private BluetoothGattCharacteristic motorInfoChar, motorCommandChar, profileChar;
    private MotorControl motorInfo;
    private byte[] profileBytes;
    private PostureProfile profile;
    private int operation, requestedDegrees, requestedSeconds;
    private byte[] awaitingNonce;
    private long awaitingCounter;
    private int acknowledgementPolls;
    private String motorMessage = "";
    private String deviceName;
    private float lastAngle = Float.NaN;
    private float polledAngle = Float.NaN;
    private UUID pending;
    private String state = "", connection = "Запуск";
    private boolean running, scanning, alertShown;
    private int generation, readToken;
    private float previousReference = Float.NaN, previousTolerance = Float.NaN;
    private int previousDelay;
    private boolean previousVibration;
    private NotificationManager notifications;

    @Override public void onCreate() {
        super.onCreate();
        BluetoothManager bm = (BluetoothManager)getSystemService(BLUETOOTH_SERVICE);
        adapter = bm == null ? null : bm.getAdapter();
        notifications = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel monitor = new NotificationChannel(MONITOR_CHANNEL, "Мониторинг Spine Smart", NotificationManager.IMPORTANCE_LOW);
        NotificationChannel alerts = new NotificationChannel(ALERT_CHANNEL, "Отклонение осанки", NotificationManager.IMPORTANCE_DEFAULT);
        alerts.enableVibration(false); alerts.setSound(null, null);
        notifications.createNotificationChannel(monitor); notifications.createNotificationChannel(alerts);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (intent != null && CONTROL.equals(intent.getAction())) {
            if (!running || operation != 0) return START_NOT_STICKY;
            int command = intent.getIntExtra("operation", 0);
            int degrees = intent.getIntExtra("degrees", 0);
            int seconds = intent.getIntExtra("seconds", 0);
            boolean available = motorInfo != null && motorInfo.ready() && command >= 1 && command <= 4
                    && (command <= 2 || profile != null);
            if (!available || (command == 4 && !PostureProfile.inRange(degrees, seconds))) {
                motorMessage = "Команда пока недоступна";
            } else {
                operation = command;
                requestedDegrees = degrees;
                requestedSeconds = seconds;
                motorMessage = "Жду подтверждения платы…";
            }
            publish(connection, lastAngle, state);
            return START_NOT_STICKY;
        }
        if (!running) {
            deviceName = DeviceSelection.get(this);
            running = true; active = true; startForeground(MONITOR_ID, monitorNotification("Ищу устройство")); scan();
        }
        else publish(connection, lastAngle, state);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() { running = false; active = false; close(); notifications.cancel(ALERT_ID); super.onDestroy(); }
    private boolean permitted() {
        return Build.VERSION.SDK_INT >= 31 ? checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED : checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification monitorNotification(String message) {
        return new Notification.Builder(this, MONITOR_CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setContentTitle("Spine Smart · мониторинг").setContentText(message).setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true).build();
    }
    private void publish(String msg, float angle, String st) {
        connection = msg;
        lastAngle = angle;
        notifications.notify(MONITOR_ID, monitorNotification(msg));
        Intent out = new Intent(UPDATE).setPackage(getPackageName());
        out.putExtra("connection", msg).putExtra("angle", angle).putExtra("state", st);
        out.putExtra("motorState", motorInfo == null ? -1 : motorInfo.state)
                .putExtra("motorSupported", motorInfoChar != null && motorCommandChar != null)
                .putExtra("motorBusy", operation != 0)
                .putExtra("profileSupported", profileChar != null)
                .putExtra("profile", profileBytes)
                .putExtra("motorMessage", motorMessage);
        sendBroadcast(out);
    }
    private void resetEpisode() { timer.reset(); if (alertShown) { notifications.cancel(ALERT_ID); alertShown = false; } }
    private void scan() {
        if (!running) return;
        resetEpisode();
        if (!permitted()) { publish("Нет разрешения Bluetooth", Float.NaN, ""); stopSelf(); return; }
        try {
            if (adapter == null || !adapter.isEnabled() || (scanner = adapter.getBluetoothLeScanner()) == null) { retry("Включите Bluetooth"); return; }
            scanning = true; int gen = ++generation; publish("Поиск " + deviceName, Float.NaN, "");
            scanner.startScan(scanCallback);
            handler.postDelayed(() -> { if (running && scanning && gen == generation) retry("Устройство не найдено"); }, 15000);
        } catch (SecurityException ex) { retry("Нет доступа к Bluetooth"); }
    }
    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult result) {
            if (result.getScanRecord() != null && deviceName.equals(result.getScanRecord().getDeviceName())) handler.post(() -> connect(result.getDevice()));
        }
        @Override public void onScanFailed(int error) { handler.post(() -> retry("Ошибка поиска: " + error)); }
    };
    private void stopScan() {
        if (scanning) { scanning = false; try { if (scanner != null && permitted()) scanner.stopScan(scanCallback); } catch (SecurityException ignored) {} }
        scanner = null;
    }
    private void connect(BluetoothDevice device) {
        if (!running || !scanning || !permitted()) return;
        stopScan(); ++generation; publish("Подключаюсь", Float.NaN, "");
        try {
            link = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (link == null) { retry("Не удалось подключиться"); return; }
            BluetoothGatt expected = link;
            handler.postDelayed(() -> { if (running && link == expected && stateChar == null) retry("Нет ответа при подключении"); }, 15000);
        } catch (SecurityException e) { retry("Нет доступа к Bluetooth"); }
    }
    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            handler.post(() -> {
                if (g != link || !running) return;
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) { retry("Связь потеряна"); return; }
                if (newState == BluetoothProfile.STATE_CONNECTED) try { if (!g.discoverServices()) retry("Нет ответа устройства"); } catch (SecurityException e) { retry("Нет доступа к Bluetooth"); }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            handler.post(() -> {
                if (g != link || !running) return;
                BluetoothGattService s = status == BluetoothGatt.GATT_SUCCESS ? g.getService(SERVICE) : null;
                if (s == null) { retry("Сервис не найден"); return; }
                stateChar = s.getCharacteristic(STATE); angleChar = s.getCharacteristic(ANGLE);
                motorInfoChar = s.getCharacteristic(MOTOR_INFO); motorCommandChar = s.getCharacteristic(MOTOR_COMMAND);
                profileChar = s.getCharacteristic(PROFILE);
                if (stateChar == null || angleChar == null) { retry("Показания недоступны"); return; }
                publish("Подключено", Float.NaN, ""); read(stateChar);
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { byte[] v = c.getValue(); deliver(g, c.getUuid(), v == null ? null : v.clone(), status); }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) { deliver(g, c.getUuid(), value == null ? null : value.clone(), status); }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            handler.post(() -> {
                if (!running || g != link || !MOTOR_COMMAND.equals(c.getUuid()) || !MOTOR_COMMAND.equals(pending)) return;
                pending = null;
                ++readToken;
                if (status != BluetoothGatt.GATT_SUCCESS) finishControl("Команду не удалось отправить");
                scheduleNextRead();
            });
        }
    };
    private void read(BluetoothGattCharacteristic c) {
        if (!running || link == null || c == null || !permitted()) return;
        pending = c.getUuid(); int token = ++readToken; BluetoothGatt expected = link;
        try {
            if (!link.readCharacteristic(c)) { retry("Ошибка запроса показаний"); return; }
            handler.postDelayed(() -> { if (running && link == expected && pending != null && token == readToken) retry("Нет свежих данных"); }, 3500);
        } catch (SecurityException e) { retry("Нет доступа к Bluetooth"); }
    }
    private void deliver(BluetoothGatt g, UUID id, byte[] value, int status) {
        handler.post(() -> {
            if (!running || g != link || pending == null || !pending.equals(id)) return;
            pending = null; ++readToken;
            if (MOTOR_INFO.equals(id)) {
                motorInfo = status == BluetoothGatt.GATT_SUCCESS && value != null ? MotorControl.decode(value) : null;
                if (!handleMotorInfo()) scheduleNextRead();
                return;
            }
            if (PROFILE.equals(id)) {
                profile = status == BluetoothGatt.GATT_SUCCESS ? PostureProfile.decode(value) : null;
                profileBytes = profile == null ? null : value;
                if (profile == null) { retry("Плата не передала настройки"); return; }
                finishSample();
                return;
            }
            if (status != BluetoothGatt.GATT_SUCCESS || value == null) { retry("Ошибка чтения датчика"); return; }
            if (STATE.equals(id)) { state = new String(value, StandardCharsets.UTF_8); read(angleChar); return; }
            if (value.length != 4) { retry("Неверные данные датчика"); return; }
            polledAngle = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).getFloat();
            if (profileChar != null) read(profileChar);
            else finishSample();
        });
    }

    private void finishSample() {
            float angle = polledAngle;
            boolean valid = !state.equals("WAIT_SENSOR") && !state.equals("NEED_CALIBRATION") && !state.equals("CALIBRATING")
                    && !state.isEmpty() && Float.isFinite(angle) && angle >= 0 && angle <= 180
                    && (profile == null || profile.calibration != PostureProfile.CALIBRATING);
            long now = SystemClock.elapsedRealtime();
            android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
            int delay = profile == null ? prefs.getInt("delay", 10) : (profile.holdMs + 999) / 1000;
            boolean vibration = prefs.getBoolean("vibration", true);
            float reference = profile == null ? prefs.getFloat("reference_angle", 0f) : 0f;
            float tolerance = profile == null ? prefs.getFloat("angle_tolerance", 15f) : profile.tenths / 10f;
            if (Float.compare(reference, previousReference) != 0 || Float.compare(tolerance, previousTolerance) != 0
                    || delay != previousDelay || vibration != previousVibration) {
                resetEpisode(); previousReference = reference; previousTolerance = tolerance;
                previousDelay = delay; previousVibration = vibration;
            }
            boolean settled = valid && (profile == null || !state.equals("MOVING"));
            boolean vibrate = timer.sample(now, angle, settled, vibration ? delay : Integer.MAX_VALUE / 1000, reference, tolerance);
            if (vibrate && vibration) {
                Vibrator v = (Vibrator)getSystemService(VIBRATOR_SERVICE);
                if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE));
            }
            boolean warn = timer.alert(now);
            if (warn && !alertShown) {
                Notification note = new Notification.Builder(MonitorService.this, ALERT_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle("Spine Smart: отклонение").setContentText("Угол вне заданного диапазона более 3 секунд.").setContentIntent(openApp()).setOngoing(true).setOnlyAlertOnce(true).build();
                notifications.notify(ALERT_ID, note); alertShown = true;
            } else if (!warn && alertShown) { notifications.cancel(ALERT_ID); alertShown = false; }
            publish(sampleMessage(state, profile != null && profile.calibration == PostureProfile.CALIBRATING, valid),
                    valid ? angle : Float.NaN, state);
            if (motorInfoChar != null && motorCommandChar != null) read(motorInfoChar);
            else scheduleNextRead();
    }

    static String sampleMessage(String state, boolean calibrating, boolean valid) {
        if ("WAIT_SENSOR".equals(state)) return "Подключено · датчик недоступен";
        if (calibrating || "CALIBRATING".equals(state)) return "Подключено · сохраняю позу";
        if ("NEED_CALIBRATION".equals(state)) return "Подключено · нужна исходная поза";
        return valid ? "Подключено · мониторинг" : "Подключено · жду показания";
    }

    private void scheduleNextRead() {
        BluetoothGatt expected = link;
        handler.postDelayed(() -> { if (running && expected == link) read(stateChar); }, 1000);
    }

    private void finishControl(String message) {
        operation = 0;
        awaitingNonce = null;
        motorMessage = message;
    }

    private boolean handleMotorInfo() {
        if (awaitingNonce != null) {
            if (motorInfo != null && motorInfo.ready() && Arrays.equals(awaitingNonce, motorInfo.nonce)
                    && motorInfo.counter == awaitingCounter) {
                if (operation <= 2 && motorInfo.enabled() == (operation == 1)) finishControl("");
                else if (operation >= 3 && profile != null && profile.counter == awaitingCounter) {
                    switch (profile.result) {
                        case 1: finishControl(operation == 4 ? "Параметры сохранены на устройстве" : ""); break;
                        case 2: finishControl("Плата не видит датчик"); break;
                        case 3: finishControl("Дождитесь окончания калибровки"); break;
                        case 4: finishControl("Параметры вне допустимого диапазона"); break;
                        case 5: finishControl("Плата не смогла сохранить параметры"); break;
                        default: finishControl("Плата не подтвердила команду");
                    }
                }
            }
            if (operation != 0 && ++acknowledgementPolls >= 4)
                finishControl("Плата не подтвердила команду. Проверьте код привязки.");
        } else if (operation != 0) {
            if (motorInfo == null || !motorInfo.ready()) finishControl("Управление сейчас недоступно");
            else if (sendMotorCommand()) return true;
        }
        publish(connection, lastAngle, state);
        return false;
    }

    private boolean sendMotorCommand() {
        try {
            SecretKey key = MotorKey.get(deviceName);
            if (key == null) { finishControl("Сначала введите код привязки"); return false; }
            byte[] packet = motorInfo.command(operation, requestedDegrees, requestedSeconds, key);
            int writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            boolean started;
            if (Build.VERSION.SDK_INT >= 33) {
                started = link.writeCharacteristic(motorCommandChar, packet, writeType) == BluetoothStatusCodes.SUCCESS;
            } else {
                motorCommandChar.setWriteType(writeType);
                started = motorCommandChar.setValue(packet) && link.writeCharacteristic(motorCommandChar);
            }
            if (!started) { finishControl("Команду не удалось отправить"); return false; }
            awaitingNonce = motorInfo.nonce;
            awaitingCounter = motorInfo.counter + 1;
            acknowledgementPolls = 0;
            pending = MOTOR_COMMAND;
            int token = ++readToken;
            BluetoothGatt expected = link;
            handler.postDelayed(() -> {
                if (running && link == expected && token == readToken && MOTOR_COMMAND.equals(pending))
                    retry("Плата не подтвердила отправку команды мотора");
            }, 3500);
            return true;
        } catch (Exception e) {
            finishControl("Не удалось отправить команду. Проверьте Bluetooth и код привязки.");
            return false;
        }
    }
    private void close() {
        stopScan(); ++generation; ++readToken; pending = null; stateChar = null; angleChar = null; state = "";
        motorInfoChar = null; motorCommandChar = null; motorInfo = null;
        profileChar = null; profile = null; profileBytes = null;
        finishControl("");
        BluetoothGatt old = link; link = null;
        if (old != null) { try { if (permitted()) old.disconnect(); } catch (SecurityException ignored) {} old.close(); }
        resetEpisode();
    }
    private void retry(String why) {
        if (!running) return;
        close(); publish(why + " · повтор", Float.NaN, ""); int gen = ++generation;
        handler.postDelayed(() -> { if (running && gen == generation) scan(); }, 5000);
    }
}
