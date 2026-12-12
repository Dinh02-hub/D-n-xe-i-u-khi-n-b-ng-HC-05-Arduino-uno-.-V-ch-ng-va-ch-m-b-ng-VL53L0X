package com.arduinodrive.ui;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import com.arduinodrive.R;
import com.arduinodrive.control.CommandJournal;
import com.arduinodrive.control.CommandJournal.Type;
import com.arduinodrive.control.ControlCommand;
import com.arduinodrive.control.DriveController;
import com.arduinodrive.simulation.SimulationTransport;
import com.arduinodrive.transport.BluetoothTransport;
import com.arduinodrive.transport.CommandTransport;
import com.arduinodrive.transport.TelemetryParser;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.slider.Slider;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ControlActivity extends BaseActivity {
    private static final String TAG = "DriveControl";
    private final String activityId = Integer.toHexString(System.identityHashCode(this));
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<View, Integer> heldPointers = new HashMap<>();
    private DriveController controller;
    private CommandTransport transport;
    private SimulationTransport simulationTransport;
    private BluetoothTransport bluetooth;
    private boolean simulation;
    private String connectionMessage;
    private final CommandJournal journal = new CommandJournal();
    private final CommandJournalAdapter journalAdapter = new CommandJournalAdapter();
    private TextView motion;
    private ListView journalList;
    private boolean journalOpen, journalConnected;
    private String lastCfgLog, lastSafeLog;
    private TelemetryParser.LightReading loggedLight;
    private int loggedLightPercent;
    private long lightLoggedAt;
    private TelemetryParser.Snapshot frontTelemetry;
    private long telemetryReceivedAt;
    private static final long TELEMETRY_STALE_MS = 1000;
    private Slider speedSlider;
    private SwitchMaterial avoidanceSwitch;
    private boolean applyingSettings, speedDragging, speedQueued, confirmedAvoidance = true;
    private boolean settingsTimedOut;
    private int confirmedSpeed = 60, sliderTarget = 60;
    private Boolean requestedAvoidance;
    private Integer requestedSpeed;
    private long settingsReceivedAt, settingsRequestAt, lastSpeedSentAt;
    private boolean resumed;
    private static final long SPEED_SEND_INTERVAL_MS = 120;
    private final Runnable sendSpeed = () -> {
        speedQueued = false;
        if (!resumed || !settingsFresh()) { renderSettings(); return; }
        requestedSpeed = sliderTarget;
        settingsRequestAt = lastSpeedSentAt = SystemClock.elapsedRealtime();
        settingsTimedOut = false;
        if (simulation) acceptSettings(confirmedAvoidance, sliderTarget, settingsRequestAt);
        else bluetooth.setSpeed(sliderTarget);
        renderSettings();
    };
    private OnBackPressedCallback journalBack;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            controller.heartbeat();
            renderTelemetry();
            renderSettings();
            handler.postDelayed(this, 175);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_control);
        applyInsets(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        motion = findViewById(R.id.motionText);
        simulation = getIntent().getBooleanExtra("simulation", false);
        Log.i(TAG, "activity=" + activityId + " onCreate simulation=" + simulation
                + " restored=" + (state != null) + " device=" + getIntent().getStringExtra("device_address"));
        if (simulation) {
            simulationTransport = new SimulationTransport(true);
            transport = simulationTransport;
            record(Type.SYS, getString(R.string.simulation_on));
        } else {
            connectionMessage = getString(R.string.connecting);
            bluetooth = new BluetoothTransport(new BluetoothTransport.Listener() {
                @Override public void onConnectionChanged(boolean connected, String error) {
                    Log.i(TAG, "activity=" + activityId + " connection_changed connected=" + connected + " error=" + error);
                    if (isDestroyed()) return;
                    if (connected) {
                        record(Type.SYS, getString(R.string.bluetooth_connected));
                    } else {
                        // Chỉ đưa tên bước lỗi vào nhật ký, tránh lưu địa chỉ và nội dung exception.
                        String stage = error == null ? "I/O" : error.split(":", 2)[0];
                        record(Type.ERROR, getString(journalConnected
                                ? R.string.journal_link_lost : R.string.journal_link_failed, stage));
                    }
                    journalConnected = connected;
                    lastCfgLog = lastSafeLog = null;
                    loggedLight = null;
                    frontTelemetry = null;
                    handler.removeCallbacks(sendSpeed);
                    speedQueued = false;
                    requestedAvoidance = null;
                    requestedSpeed = null;
                    confirmedAvoidance = true;
                    confirmedSpeed = sliderTarget = 60;
                    settingsReceivedAt = 0;
                    settingsTimedOut = false;
                    safetyStop(); // Đổi kết nối yêu cầu nhấn lại nút lái.
                    connectionMessage = connected ? getString(R.string.bluetooth_connected_short)
                            : getString(R.string.connection_lost, error);
                    updateAvailability();
                    render(ControlCommand.stop());
                    renderTelemetry();
                }
                @Override public void onCommandSent(ControlCommand command) {
                    if (!isDestroyed()) onCommand(command, Type.TX);
                }
                @Override public void onConfigurationSent(String frame) {
                    if (isDestroyed()) return;
                    String command = frame.trim();
                    if (command.equals("H:1") || command.equals("H:0")) {
                        record(Type.TX, getString(command.equals("H:1")
                                ? R.string.journal_light_enable : R.string.journal_light_disable, command));
                    } else {
                        record(Type.TX, command);
                    }
                }
                @Override public void onTelemetry(TelemetryParser.Snapshot snapshot, long receivedAt) {
                    if (isDestroyed()) return;
                    if (frontTelemetry == null || snapshot.state != frontTelemetry.state
                            || snapshot.obstacle != frontTelemetry.obstacle) {
                        String range = snapshot.distanceCm < 0 ? "-1"
                                : String.format(Locale.US, "%.1f cm", snapshot.distanceCm);
                        record(Type.RX, "DIST:" + range + " · OBSTACLE:" + (snapshot.obstacle ? 1 : 0)
                                + " · STATE:" + snapshot.state.name());
                    }
                    frontTelemetry = snapshot;
                    telemetryReceivedAt = receivedAt;
                    renderTelemetry();
                }
                @Override public void onSettings(boolean enabled, int speed, long receivedAt) {
                    if (isDestroyed()) return;
                    String frame = "CFG:" + (enabled ? 1 : 0) + "," + speed;
                    if (!frame.equals(lastCfgLog)) record(Type.RX, frame);
                    lastCfgLog = frame;
                    acceptSettings(enabled, speed, receivedAt);
                }
                @Override public void onSafetySettings(TelemetryParser.SafetySettings settings) {
                    if (isDestroyed()) return;
                    String frame = "SAFE:" + settings.distanceCm + "," + settings.intervalMs + ","
                            + settings.slowdownZoneCm + "," + settings.brakeMs;
                    if (!frame.equals(lastSafeLog)) record(Type.RX, frame);
                    lastSafeLog = frame;
                }
                @Override public void onLight(TelemetryParser.LightReading reading, long receivedAt) {
                    if (isDestroyed()) return;
                    if (loggedLight == null || loggedLight.saveStatus != reading.saveStatus) {
                        record(Type.RX, getString(R.string.journal_settings_storage,
                                getString(storageLabel(reading.saveStatus))));
                    }
                    if (loggedLight == null || loggedLight.enabled != reading.enabled
                            || (loggedLight.percent < 0) != (reading.percent < 0)
                            || (loggedLightPercent != reading.percent && receivedAt - lightLoggedAt >= 2000)) {
                        record(Type.RX, getString(R.string.journal_light, lightValue(reading),
                                getString(lightLabel(reading))));
                        lightLoggedAt = receivedAt;
                        loggedLightPercent = reading.percent;
                    }
                    loggedLight = reading;
                    renderLight();
                    renderSettings();
                }
            });
            transport = bluetooth;
        }
        // Bluetooth báo sau khi ghi thành công, còn mô phỏng báo ngay.
        controller = new DriveController(transport, command -> {
            if (simulation) onCommand(command, Type.SYS);
        });
        setupJournal();
        setupConfiguration();
        bindHoldButton(findViewById(R.id.forwardButton), 'F');
        bindHoldButton(findViewById(R.id.reverseButton), 'B');
        bindHoldButton(findViewById(R.id.leftButton), 'L');
        bindHoldButton(findViewById(R.id.rightButton), 'R');
        View stop = findViewById(R.id.stopButton);
        stop.setOnClickListener(view -> safetyStop());
        stop.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) view.performClick();
            return true;
        });
        SwitchMaterial mode = findViewById(R.id.simulationSwitch);
        mode.setChecked(simulation);
        mode.setEnabled(simulation); // Chỉ cho đổi chế độ từ phiên mô phỏng.
        mode.setOnCheckedChangeListener((button, enabled) -> {
            safetyStop();
            simulationTransport.setEnabled(enabled);
            record(Type.SYS, getString(enabled ? R.string.simulation_on : R.string.journal_simulation_disabled));
            updateAvailability();
            render(ControlCommand.stop());
        });
        findViewById(R.id.backButton).setOnClickListener(view -> finish());
        findViewById(R.id.settingsButton).setOnClickListener(view -> {
            safetyStop();
            startActivity(new Intent(this, SettingsActivity.class));
        });
        updateAvailability();
        render(ControlCommand.stop());
        renderTelemetry();
        if (!simulation) connectBluetooth();
    }

    @SuppressLint("MissingPermission")
    private void connectBluetooth() {
        String address = getIntent().getStringExtra("device_address");
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        try {
            if (address == null || adapter == null || !adapter.isEnabled()) {
                Log.w(TAG, "activity=" + activityId + " connect_preflight_failed address=" + address
                        + " adapterPresent=" + (adapter != null));
                connectionMessage = getString(R.string.select_device_first);
                record(Type.ERROR, connectionMessage);
                updateAvailability();
                return;
            }
            Log.i(TAG, "activity=" + activityId + " connect_dispatch address=" + address);
            bluetooth.connect(adapter, adapter.getRemoteDevice(address));
        } catch (SecurityException | IllegalArgumentException error) {
            Log.e(TAG, "activity=" + activityId + " connect_preflight_failure", error);
            connectionMessage = getString(R.string.connection_lost, error.getMessage());
            record(Type.ERROR, getString(R.string.journal_preflight_error));
            updateAvailability();
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void bindHoldButton(View button, char direction) {
        button.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!canDrive() || heldPointers.containsKey(view)) return true;
                    heldPointers.put(view, event.getPointerId(0));
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                    view.setPressed(true);
                    controller.press(direction);
                    animatePress(view, true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    Integer pointer = heldPointers.get(view);
                    if (pointer != null && pointer >= 0) {
                        int index = event.findPointerIndex(pointer);
                        if (index < 0 || event.getX(index) < 0 || event.getX(index) > view.getWidth()
                                || event.getY(index) < 0 || event.getY(index) > view.getHeight())
                            releaseButton(view, direction);
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    Integer owner = heldPointers.get(view);
                    if (owner != null && event.getPointerId(event.getActionIndex()) == owner)
                        releaseButton(view, direction);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    releaseButton(view, direction);
                    return true;
                default: return true;
            }
        });
        button.setOnKeyListener((view, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_CENTER && keyCode != KeyEvent.KEYCODE_ENTER
                    && keyCode != KeyEvent.KEYCODE_SPACE) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && canDrive() && !heldPointers.containsKey(view)) {
                heldPointers.put(view, -2);
                view.setPressed(true);
                controller.press(direction);
                animatePress(view, true);
            } else if (event.getAction() == KeyEvent.ACTION_UP) releaseButton(view, direction);
            return true;
        });
    }

    private boolean canDrive() { return resumed && !journalOpen && controller.isAvailable(); }
    private void releaseButton(View view, char direction) {
        if (heldPointers.remove(view) == null) return;
        view.setPressed(false);
        controller.release(direction);
        animatePress(view, false);
    }
    private void safetyStop() {
        if (controller == null) return;
        for (View view : heldPointers.keySet()) {
            view.setPressed(false);
            animatePress(view, false);
        }
        heldPointers.clear();
        controller.stop();
        render(ControlCommand.stop());
    }
    private void updateAvailability() {
        boolean ready = transport.isAvailable() && resumed && !journalOpen;
        int[] ids = {R.id.forwardButton, R.id.reverseButton, R.id.leftButton, R.id.rightButton};
        for (int id : ids) findViewById(id).setEnabled(ready);
        ((TextView) findViewById(R.id.controlStatus)).setText(simulation
                ? getString(transport.isAvailable() ? R.string.simulation_on : R.string.simulation_off)
                : connectionMessage);
        renderSettings();
    }
    private boolean settingsFresh() {
        return transport.isAvailable() && (simulation || (settingsReceivedAt != 0
                && SystemClock.elapsedRealtime() - settingsReceivedAt < TELEMETRY_STALE_MS));
    }
    private boolean canConfigure() { return canDrive() && settingsFresh(); }
    private void setupConfiguration() {
        speedSlider = findViewById(R.id.speedSlider);
        ((SpeedArcView) findViewById(R.id.speedArc)).bindValueLabel(findViewById(R.id.speedValue));
        avoidanceSwitch = findViewById(R.id.avoidanceSwitch);
        avoidanceSwitch.setOnCheckedChangeListener((button, enabled) -> {
            if (applyingSettings) return;
            if (!canConfigure()) { renderSettings(); return; }
            safetyStop(); // Đổi chế độ yêu cầu nhấn lại hướng lái.
            requestedAvoidance = enabled;
            settingsRequestAt = SystemClock.elapsedRealtime();
            settingsTimedOut = false;
            if (simulation) acceptSettings(enabled, confirmedSpeed, settingsRequestAt);
            else bluetooth.setAvoidance(enabled);
            renderSettings(); // Giữ giá trị đã xác nhận cho tới khi nhận CFG mới.
        });
        speedSlider.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser && !applyingSettings) requestSpeed(Math.round(value));
        });
        speedSlider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(Slider slider) { speedDragging = true; }
            @Override public void onStopTrackingTouch(Slider slider) {
                speedDragging = false;
                requestSpeed(Math.round(slider.getValue()));
            }
        });
        renderSettings();
    }
    private void requestSpeed(int value) {
        if (!canConfigure()) return;
        sliderTarget = value;
        if (value == 0) safetyStop(); // Xóa lệnh F đang giữ trước khi có thể tăng tốc lại.
        handler.removeCallbacks(sendSpeed);
        speedQueued = true;
        long remaining = SPEED_SEND_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastSpeedSentAt);
        handler.postDelayed(sendSpeed, Math.max(0, remaining));
        renderSettings(); // Hiện ngay giá trị xem trước cùng trạng thái xác nhận của Arduino.
    }
    private void acceptSettings(boolean enabled, int speed, long receivedAt) {
        settingsReceivedAt = receivedAt;
        confirmedAvoidance = enabled;
        confirmedSpeed = speed;
        if (requestedAvoidance != null && requestedAvoidance == enabled) requestedAvoidance = null;
        if (requestedSpeed != null && requestedSpeed == speed) requestedSpeed = null;
        if (speed == 0 && controller.getActiveCommand() != 'S') safetyStop();
        renderSettings();
        renderTelemetry();
    }
    private void renderSettings() {
        if (speedSlider == null) return;
        if ((requestedAvoidance != null || requestedSpeed != null)
                && SystemClock.elapsedRealtime() - settingsRequestAt >= 2000) {
            requestedAvoidance = null;
            requestedSpeed = null;
            settingsTimedOut = true;
        }
        boolean fresh = settingsFresh();
        boolean pending = speedQueued || requestedAvoidance != null || requestedSpeed != null;
        applyingSettings = true;
        avoidanceSwitch.setChecked(confirmedAvoidance);
        if (!speedDragging && !speedQueued && requestedSpeed == null) speedSlider.setValue(confirmedSpeed);
        applyingSettings = false;
        avoidanceSwitch.setEnabled(canConfigure() && !pending);
        speedSlider.setEnabled(canConfigure() && requestedAvoidance == null);
        boolean preview = fresh && (speedQueued || requestedSpeed != null);
        int shown = preview ? sliderTarget : confirmedSpeed;
        ((SpeedArcView) findViewById(R.id.speedArc)).setSpeed(shown, fresh);
        TelemetryParser.LightReading light = bluetooth == null ? null : bluetooth.getFreshLight();
        ((TextView) findViewById(R.id.settingsStatus)).setText(!fresh ? getString(R.string.settings_syncing)
                : settingsTimedOut ? getString(R.string.settings_unconfirmed)
                : preview ? getString(R.string.speed_preview_status, confirmedSpeed)
                : pending ? getString(R.string.settings_sending)
                : simulation ? getString(R.string.simulation_on) : light == null
                ? getString(R.string.settings_confirmed) : getString(storageLabel(light.saveStatus)));
    }
    private void setupJournal() {
        View header = findViewById(R.id.journalHeader);
        ((TextView) header.findViewById(R.id.journalTime)).setText(R.string.journal_time);
        ((TextView) header.findViewById(R.id.journalType)).setText(R.string.journal_type);
        ((TextView) header.findViewById(R.id.journalMessage)).setText(R.string.journal_message);
        journalList = findViewById(R.id.commandLog);
        journalList.setEmptyView(findViewById(R.id.journalEmpty));
        journalList.setAdapter(journalAdapter);
        journalBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { showJournal(false); }
        };
        getOnBackPressedDispatcher().addCallback(this, journalBack);
        findViewById(R.id.logButton).setOnClickListener(view -> {
            if (!heldPointers.isEmpty() || controller.getActiveCommand() != 'S') {
                Toast.makeText(this, R.string.journal_release_controls, Toast.LENGTH_SHORT).show();
                return;
            }
            showJournal(true);
        });
        findViewById(R.id.closeLogButton).setOnClickListener(view -> showJournal(false));
        findViewById(R.id.clearJournalButton).setOnClickListener(view -> {
            journal.clear();
            refreshJournal();
        });
    }

    private void showJournal(boolean open) {
        // Cả hai giao diện dùng chung cửa sổ ngang và giữ nguyên phiên Bluetooth.
        journalOpen = open;
        journalBack.setEnabled(open);
        findViewById(R.id.drivePanel).setVisibility(open ? View.GONE : View.VISIBLE);
        findViewById(R.id.journalPanel).setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) {
            refreshJournal();
            journalList.setSelection(journalAdapter.getCount() - 1);
        } else {
            journalAdapter.submit(Collections.emptyList());
        }
        updateAvailability();
    }

    private void refreshJournal() {
        if (!journalOpen) return;
        journalAdapter.submit(journal.snapshot());
        findViewById(R.id.clearJournalButton).setEnabled(journalAdapter.getCount() > 0);
    }

    private void record(Type type, String message) {
        journal.append(type, message);
        refreshJournal();
    }

    private void onCommand(ControlCommand command, Type type) {
        int format = type == Type.SYS ? R.string.journal_simulation_motion : R.string.journal_motion;
        int action = command.value == 'S' ? R.string.stop : motionLabel(command);
        if (journal.appendCommand(type, command, getString(format, getString(action), String.valueOf(command.value)))) {
            refreshJournal();
        }
        render(ControlCommand.of(controller.getActiveCommand()));
    }

    private int motionLabel(ControlCommand command) {
        switch (command.value) {
            case 'F': return R.string.moving_forward;
            case 'B': return R.string.moving_reverse;
            case 'L': return R.string.turn_left;
            case 'R': return R.string.turn_right;
            default: return R.string.stopped;
        }
    }

    private void render(ControlCommand command) {
        if (!transport.isAvailable() || !resumed) command = ControlCommand.stop();
        motion.setText(getString(R.string.requested_motion, getString(motionLabel(command))));
    }
    private void animatePress(View view, boolean pressed) {
        view.animate().cancel();
        view.animate().scaleX(pressed ? 0.975f : 1f).scaleY(pressed ? 0.975f : 1f)
                .setDuration(80).start();
    }
    private void renderTelemetry() {
        renderLight();
        boolean hasTelemetry = !simulation && transport.isAvailable() && frontTelemetry != null;
        boolean fresh = hasTelemetry && SystemClock.elapsedRealtime() - telemetryReceivedAt < TELEMETRY_STALE_MS;
        TextView distance = findViewById(R.id.frontDistance);
        TextView status = findViewById(R.id.frontStatus);
        MaterialCardView card = findViewById(R.id.sensorCard);
        boolean sensorFault = hasTelemetry && frontTelemetry.state == TelemetryParser.State.SENSOR_FAULT;
        View sensorWarning = findViewById(R.id.sensorWarning);
        int warningVisibility = sensorFault ? View.VISIBLE : View.GONE;
        if (sensorWarning.getVisibility() != warningVisibility) sensorWarning.setVisibility(warningVisibility);
        boolean warning = fresh && !sensorFault && frontTelemetry.obstacle;
        String distanceText = sensorFault ? getString(R.string.front_distance_fault)
                : fresh && frontTelemetry.distanceCm >= 0
                ? getString(R.string.front_distance, frontTelemetry.distanceCm)
                : getString(R.string.front_distance_unknown);
        int statusText = R.string.sensor_no_data;
        if (fresh) {
            switch (frontTelemetry.state) {
                case BLOCKED: statusText = R.string.obstacle_blocked; break;
                case SENSOR_FAULT: break;
                default: statusText = R.string.sensor_ready;
            }
            if (!sensorFault && settingsFresh() && !confirmedAvoidance) statusText = R.string.avoidance_off;
        }
        if (!distanceText.contentEquals(distance.getText())) distance.setText(distanceText);
        if (!getString(statusText).contentEquals(status.getText())) {
            status.setText(statusText);
            status.setAlpha(0.65f);
            status.animate().alpha(1f).setDuration(120).start();
        }
        int color = themeColor(warning ? R.attr.driveWarningInk : R.attr.driveMuted);
        status.setTextColor(color);
        distance.setTextColor(themeColor(warning ? R.attr.driveWarningInk : R.attr.driveInk));
        card.setCardBackgroundColor(themeColor(warning ? R.attr.driveWarningSurface : R.attr.driveSurface));
        card.setStrokeColor(themeColor(warning ? R.attr.driveDanger : R.attr.driveLine));
    }

    static int storageLabel(TelemetryParser.SaveStatus status) {
        switch (status) {
            case P: return R.string.settings_save_pending;
            case S: return R.string.settings_saved;
            default: return R.string.settings_using_defaults;
        }
    }

    private String lightValue(TelemetryParser.LightReading light) {
        return light == null || light.percent < 0 ? getString(R.string.value_unknown)
                : getString(R.string.light_percent, light.percent);
    }

    private int lightLabel(TelemetryParser.LightReading light) {
        if (light == null) return bluetooth != null && !bluetooth.isAvailable()
                ? R.string.light_disconnected : R.string.light_no_data;
        if (!light.enabled) return R.string.light_off;
        if (light.percent < 0) return R.string.light_no_data;
        switch (light.level()) {
            case DARK: return R.string.light_dark;
            case NORMAL: return R.string.light_normal;
            case GOOD: return R.string.light_good;
            default: return R.string.light_strong;
        }
    }

    private void renderLight() {
        TelemetryParser.LightReading light = bluetooth == null ? null : bluetooth.getFreshLight();
        TextView value = findViewById(R.id.lightValue);
        TextView status = findViewById(R.id.lightStatus);
        String percent = lightValue(light);
        String label = getString(lightLabel(light));
        if (!percent.contentEquals(value.getText())) value.setText(percent);
        if (!label.contentEquals(status.getText())) status.setText(label);
    }
    @Override protected void onResume() {
        super.onResume();
        if (controller == null) return;
        resumed = true;
        safetyStop();
        updateAvailability();
        handler.postDelayed(tick, 175);
    }
    @Override protected void onPause() {
        Log.i(TAG, "activity=" + activityId + " onPause stop_controls socket_retained");
        resumed = false;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(sendSpeed);
        speedQueued = false;
        safetyStop();
        updateAvailability();
        super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && resumed && controller != null && !journalOpen) safetyStop();
    }
    @Override protected void onDestroy() {
        Log.i(TAG, "activity=" + activityId + " onDestroy finishing=" + isFinishing()
                + " changingConfigurations=" + isChangingConfigurations() + " closing_socket=" + (bluetooth != null));
        handler.removeCallbacks(tick);
        handler.removeCallbacks(sendSpeed);
        speedQueued = false;
        if (bluetooth != null) bluetooth.close();
        super.onDestroy();
    }
}
