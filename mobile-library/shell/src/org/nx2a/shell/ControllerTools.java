package org.nx2a.shell;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.hardware.BatteryState;
import android.hardware.input.InputManager;
import android.provider.Settings;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class ControllerTools implements InputManager.InputDeviceListener {
    private static final int[] AXES = {
        MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
        MotionEvent.AXIS_RX, MotionEvent.AXIS_RY, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
        MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y
    };

    private final ShellActivity activity;
    private final InputManager input;
    private SettingsPage home;
    private LinearLayout rows;
    private TestPage test;
    private boolean listening;

    ControllerTools(ShellActivity activity) {
        this.activity = activity;
        input = activity.getSystemService(InputManager.class);
    }

    void resume() {
        if (input != null && !listening) {
            input.registerInputDeviceListener(this, null);
            listening = true;
        }
        refresh();
    }

    void pause() {
        if (listening) {
            input.unregisterInputDeviceListener(this);
            listening = false;
        }
        if (test != null && test.page.isShowing()) test.clear();
    }

    @Override public void onInputDeviceAdded(int id) { refresh(); }
    @Override public void onInputDeviceChanged(int id) { refresh(); }
    @Override public void onInputDeviceRemoved(int id) { refresh(); }

    static boolean isController(InputDevice device) {
        if (device == null || device.isVirtual() || !device.isEnabled()) return false;
        boolean joystick = device.supportsSource(InputDevice.SOURCE_JOYSTICK);
        // HyperOS exposes its internal uinput device as a gamepad without a controller number.
        return (joystick || device.supportsSource(InputDevice.SOURCE_GAMEPAD))
            && (device.isExternal() || device.getControllerNumber() > 0 || joystick);
    }

    void show(boolean mappingAvailable, Runnable mapping) {
        if (home != null && home.isShowing()) return;
        home = new SettingsPage(activity, R.string.controllers);
        home.section(R.string.connected_controllers);
        rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        home.item(rows);
        home.section(R.string.controller_tools);
        home.action(R.string.pad_mapping, mappingAvailable, mapping);
        home.action(R.string.button_test, true, () -> showTest(null));
        home.footer(R.string.controller_pair, () -> {
            try {
                activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException error) {
                activity.feedback(R.string.controller_pair_unavailable);
            }
        });
        activity.showSettingsPage(home);
        refresh();
    }

    private List<InputDevice> controllers() {
        List<InputDevice> pads = new ArrayList<>();
        if (input != null) for (int id : input.getInputDeviceIds()) {
            InputDevice device = input.getInputDevice(id);
            if (isController(device)) pads.add(device);
        }
        pads.sort(Comparator.comparing(InputDevice::getName, String.CASE_INSENSITIVE_ORDER)
            .thenComparingInt(InputDevice::getId));
        return pads;
    }

    private void refresh() {
        boolean showHome = home != null && home.isShowing();
        boolean showTest = test != null && test.page.isShowing();
        if (!showHome && !showTest) return;
        List<InputDevice> pads = controllers();
        if (showHome) {
            View focused = rows.findFocus();
            Object focusedId = focused == null ? null : focused.getTag();
            rows.removeAllViews();
            if (pads.isEmpty()) {
                rows.addView(readout(activity.getString(R.string.no_controllers) + "\n" +
                    activity.getString(R.string.controller_connect_hint)));
            } else {
                for (InputDevice device : pads) {
                    int id = device.getId();
                    TextView row = home.link(deviceLabel(device, pads) + "\n" + status(device), true, () -> {
                        InputDevice current = input.getInputDevice(id);
                        if (isController(current) && device.getDescriptor().equals(current.getDescriptor()))
                            showTest(current);
                        else refresh();
                    });
                    row.setTag(id);
                    rows.addView(row);
                }
            }
            View restored = focusedId == null ? null : rows.findViewWithTag(focusedId);
            if (restored != null) restored.requestFocus();
        }
        if (showTest) test.updateDevice(pads);
    }

    private String status(InputDevice device) {
        BatteryState battery = device.getBatteryState();
        float capacity = battery.isPresent() ? battery.getCapacity() : Float.NaN;
        if (capacity < 0f || capacity > 1f || Float.isNaN(capacity))
            return activity.getString(R.string.controller_connected);
        return activity.getString(R.string.controller_battery, NumberFormat.getPercentInstance().format(capacity));
    }

    private String deviceLabel(InputDevice device, List<InputDevice> pads) {
        int index = 0, count = 0;
        for (InputDevice pad : pads) {
            if (!device.getName().equals(pad.getName())) continue;
            count++;
            if (pad.getId() == device.getId()) index = count;
        }
        return count > 1 ? activity.getString(R.string.controller_numbered, device.getName(), index) : device.getName();
    }

    private void showTest(InputDevice selected) {
        if (test != null && test.page.isShowing()) return;
        List<InputDevice> pads = controllers();
        if (selected == null && pads.size() == 1) selected = pads.get(0);
        test = new TestPage(selected, pads);
        activity.showSettingsPage(test.page);
    }

    private TextView readout(CharSequence message) {
        TextView value = new TextView(activity);
        value.setText(message);
        value.setTextSize(16);
        value.setTextColor(activity.launcherColors().text);
        value.setPadding(activity.dp(16), activity.dp(15), activity.dp(16), activity.dp(15));
        return value;
    }

    private final class TestPage {
        private final SettingsPage page = new SettingsPage(activity, R.string.button_test);
        private final ControllerMeter meter = new ControllerMeter(activity);
        private final ControllerDpad dpad = new ControllerDpad(activity);
        private final TextView deviceStatus = readout("");
        private final TextView keys = readout("");
        private final TextView axes = readout("");
        private final Set<Integer> pressed = new LinkedHashSet<>();
        private int hatDirections;
        private String descriptor;
        private String name;
        private int deviceId = -1;
        private boolean distinguishable = true;

        TestPage(InputDevice selected, List<InputDevice> pads) {
            page.item(deviceStatus);
            page.section(R.string.controller_test_buttons);
            LinearLayout buttons = new LinearLayout(activity);
            buttons.setGravity(android.view.Gravity.CENTER_VERTICAL);
            buttons.addView(dpad, new LinearLayout.LayoutParams(activity.dp(108), activity.dp(108)));
            buttons.addView(keys, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            page.item(buttons);
            page.section(R.string.controller_test_axes);
            page.item(meter);
            page.item(axes);
            clear();
            if (selected != null) select(selected, pads);
            updateDevice(pads);
            page.setOnGenericMotionListener(this::motion);
            page.setOnKeyListener((dialog, code, event) -> key(code, event));
        }

        private void select(InputDevice device, List<InputDevice> pads) {
            deviceId = device.getId();
            descriptor = device.getDescriptor();
            name = deviceLabel(device, pads);
            deviceStatus.setText(name + "\n" + status(device));
        }

        private void updateDevice(List<InputDevice> pads) {
            if (descriptor == null) {
                if (pads.size() != 1) {
                    deviceStatus.setText(pads.isEmpty() ? R.string.controller_test_no_device : R.string.button_test_help);
                    return;
                }
                select(pads.get(0), pads);
            }
            InputDevice current = null, match = null;
            for (InputDevice pad : pads) {
                if (!descriptor.equals(pad.getDescriptor())) continue;
                if (pad.getId() == deviceId) current = pad;
                if (match != null) distinguishable = false;
                match = pad;
            }
            if (current != null) {
                select(current, pads);
            } else if (match != null && distinguishable) {
                clear();
                select(match, pads);
            } else {
                deviceId = -1;
                clear();
                deviceStatus.setText(name + "\n" + activity.getString(distinguishable
                    ? R.string.controller_disconnected : R.string.controller_choose_again));
            }
        }

        private boolean accepts(InputDevice device) {
            if (descriptor == null) {
                List<InputDevice> pads = controllers();
                select(device, pads);
                updateDevice(pads);
            }
            return device.getId() == deviceId && descriptor.equals(device.getDescriptor());
        }

        private boolean key(int code, KeyEvent event) {
            int direction = ControllerDpad.directionsForKey(code);
            if (direction == 0 && !event.isFromSource(InputDevice.SOURCE_GAMEPAD)
                    && !event.isFromSource(InputDevice.SOURCE_DPAD)) return false;
            if (direction == 0 && !KeyEvent.isGamepadButton(code) && code != KeyEvent.KEYCODE_DPAD_CENTER)
                return false;
            InputDevice device = event.getDevice();
            if (!isController(device)) return false;
            if (!accepts(device)) return true;
            if (event.getAction() == KeyEvent.ACTION_DOWN && pressed.add(code)) showPressed();
            if (event.getAction() == KeyEvent.ACTION_UP && pressed.remove(code)) showPressed();
            return true;
        }

        private void showPressed() {
            int directions = hatDirections;
            List<String> names = new ArrayList<>();
            for (int code : pressed) {
                int direction = ControllerDpad.directionsForKey(code);
                if (direction != 0) directions |= direction;
                else names.add(KeyEvent.keyCodeToString(code).replace("KEYCODE_BUTTON_", "").replace("KEYCODE_", ""));
            }
            dpad.setDirections(directions);
            if (directions != 0) names.add(dpad.getContentDescription().toString());
            if (names.isEmpty()) keys.setText(R.string.controller_test_waiting);
            else keys.setText(String.join("  ·  ", names));
        }

        private boolean motion(MotionEvent event) {
            if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)
                    || event.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
            InputDevice device = event.getDevice();
            if (!isController(device)) return false;
            int directions = ControllerDpad.directionsForHat(event.getAxisValue(MotionEvent.AXIS_HAT_X),
                event.getAxisValue(MotionEvent.AXIS_HAT_Y));
            if ((descriptor == null && directions == 0) || !accepts(device)) return true;
            if (hatDirections != directions) {
                hatDirections = directions;
                showPressed();
            }
            meter.update(device, event);
            List<String> positions = new ArrayList<>();
            for (int axis : AXES) {
                if (device.getMotionRange(axis, event.getSource()) == null) continue;
                positions.add(MotionEvent.axisToString(axis).replace("AXIS_", "") + " " +
                    Math.round(100 * event.getAxisValue(axis)) + "%");
            }
            if (!positions.isEmpty()) axes.setText(String.join("   ", positions));
            return true;
        }

        private void clear() {
            pressed.clear();
            hatDirections = 0;
            showPressed();
            axes.setText(R.string.controller_test_waiting);
            meter.clear();
        }
    }
}
