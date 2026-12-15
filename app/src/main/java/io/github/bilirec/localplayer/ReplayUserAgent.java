package io.github.bilirec.localplayer;

import android.os.Build;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

/** A consistent device model label for HTTP logs across the app's network clients. */
final class ReplayUserAgent {
    static final String VALUE = forModel(Build.MODEL);
    private static final String HEX = "0123456789ABCDEF";

    private ReplayUserAgent() {}

    static String forModel(String model) {
        String name = model == null ? "" : model.trim();
        if (name.isEmpty()) name = "unknown";
        StringBuilder agent = new StringBuilder("Bilirec-player-");
        for (byte octet : name.getBytes(StandardCharsets.UTF_8)) {
            int value = octet & 0xff;
            if (value >= 0x20 && value <= 0x7e) {
                agent.append((char) value);
            } else {
                agent.append('%').append(HEX.charAt(value >>> 4)).append(HEX.charAt(value & 15));
            }
        }
        return agent.toString();
    }

    static void applyTo(HttpURLConnection connection) {
        connection.setRequestProperty("User-Agent", VALUE);
    }
}
