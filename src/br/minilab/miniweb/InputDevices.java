package br.minilab.miniweb;

import android.os.Build;
import android.view.InputDevice;

import java.util.ArrayList;
import java.util.List;

/**
 * Which input devices are connected, as RetroArch's autoconfig sees them: Android gives each device its name, vendor
 * and product ids and its sources (gamepad, joystick, keyboard, mouse). From that:
 * <ul>
 *   <li>mode: "gamepad" (a physical gamepad, built-in or external), else "keyboard" (an external alphabetic keyboard
 *   or a mouse), else "touch" (only the screen: the on-screen gamepad is the controller);</li>
 *   <li>the gamepad's name ("Retroid Pocket Controller") and family from the vendor id (xbox, playstation, nintendo:
 *   the button labels and the A/B position differ), for messages and for game patches. Other vendors: the family
 *   of the controller in miniWEB-db (RetroArch autoconfig and SDL_GameControllerDB, by vendor:product), see
 *   {@link #scan(android.content.Context)}.</li>
 * </ul>
 */
final class InputDevices {
    static final String GAMEPAD = "gamepad", KEYBOARD = "keyboard", TOUCH = "touch";

    static final class Info {
        String mode = TOUCH;
        String gamepad = "";      // name of the first gamepad
        String family = "";       // xbox, playstation, nintendo or ""
        int vendor, product;
        boolean keyboard, mouse;
        final List<String> gamepads = new ArrayList<>();

        boolean sameAs(Info o) {
            return o != null && mode.equals(o.mode) && gamepads.equals(o.gamepads) && keyboard == o.keyboard && mouse == o.mouse;
        }

        /** For the debug log: "gamepad Retroid Pocket Controller (2022:3001)". */
        @Override
        public String toString() {
            return mode + (gamepad.isEmpty() ? "" : " " + gamepad + String.format(" (%04x:%04x)", vendor, product))
                    + (keyboard ? " +keyboard" : "") + (mouse ? " +mouse" : "");
        }
    }

    private InputDevices() { }

    static boolean isGamepad(InputDevice d) {
        int s = d.getSources();
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    /** Built-in devices (power key, headset jack, touch screen) are left out where Android says so (API 29+). */
    private static boolean external(InputDevice d) {
        return Build.VERSION.SDK_INT < 29 || d.isExternal();
    }

    /** {@link #scan()} plus the miniWEB-db family of a controller whose vendor says nothing (8BitDo, PowerA...).
     *  Android's own name is kept: several devices share ids (the Retroid Pocket Classic reports the Pocket 5's). */
    static Info scan(android.content.Context c) {
        Info r = scan();
        if (c != null && !r.gamepads.isEmpty() && r.family.isEmpty()) {
            String[] k = GameDb.controller(c, r.vendor, r.product);
            if (k != null) {
                r.family = k[1];
                if (r.gamepad.isEmpty()) r.gamepad = k[0];
            }
        }
        return r;
    }

    static Info scan() {
        Info r = new Info();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            if (isGamepad(d)) {
                String name = d.getName() == null ? "" : d.getName().trim();
                if (r.gamepads.isEmpty()) {
                    r.gamepad = name;
                    r.vendor = d.getVendorId();
                    r.product = d.getProductId();
                    r.family = family(r.vendor);
                }
                r.gamepads.add(name);
                continue;
            }
            int s = d.getSources();
            if (d.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC && external(d)) r.keyboard = true;
            if ((s & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE && external(d)) r.mouse = true;
        }
        r.mode = !r.gamepads.isEmpty() ? GAMEPAD : (r.keyboard || r.mouse) ? KEYBOARD : TOUCH;
        return r;
    }

    /** Button layout family from the USB vendor id. */
    static String family(int vendor) {
        switch (vendor) {
            case 0x045e: return "xbox";          // Microsoft
            case 0x054c: return "playstation";   // Sony
            case 0x057e: return "nintendo";      // Nintendo
            default: return "";
        }
    }
}
