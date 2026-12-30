package org.amnezia.awg.backend;

import org.amnezia.awg.config.InetNetwork;
import org.amnezia.awg.config.ParseException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Dostup: Local network, link-local, multicast and broadcast prefixes that should bypass the VPN
 * when "Allow local network" is enabled (so Cast, Google TV remote, printers and LAN devices work).
 */
public final class LanBypassRoutes {
    /** Excluded directly via VpnService.Builder.excludeRoute on Android 13+ (API 33+). */
    public static final List<InetNetwork> EXCLUDED_V4 = parseAll(
            "10.0.0.0/8",
            "169.254.0.0/16",
            "172.16.0.0/12",
            "192.168.0.0/16",
            "224.0.0.0/4",
            "255.255.255.255/32"
    );

    public static final List<InetNetwork> EXCLUDED_V6 = parseAll(
            "fc00::/7",
            "fe80::/10",
            "ff00::/8"
    );

    /**
     * Complement of EXCLUDED_V4 (plus 240.0.0.0/4 reserved/broadcast) in 0.0.0.0/0,
     * used with VpnService.Builder.addRoute on Android 8–12 (API 26–32) where excludeRoute does not exist.
     */
    public static final List<InetNetwork> PUBLIC_V4 = parseAll(
            "0.0.0.0/5",
            "8.0.0.0/7",
            "11.0.0.0/8",
            "12.0.0.0/6",
            "16.0.0.0/4",
            "32.0.0.0/3",
            "64.0.0.0/2",
            "128.0.0.0/3",
            "160.0.0.0/5",
            "168.0.0.0/8",
            "169.0.0.0/9",
            "169.128.0.0/10",
            "169.192.0.0/11",
            "169.224.0.0/12",
            "169.240.0.0/13",
            "169.248.0.0/14",
            "169.252.0.0/15",
            "169.255.0.0/16",
            "170.0.0.0/7",
            "172.0.0.0/12",
            "172.32.0.0/11",
            "172.64.0.0/10",
            "172.128.0.0/9",
            "173.0.0.0/8",
            "174.0.0.0/7",
            "176.0.0.0/4",
            "192.0.0.0/9",
            "192.128.0.0/11",
            "192.160.0.0/13",
            "192.169.0.0/16",
            "192.170.0.0/15",
            "192.172.0.0/14",
            "192.176.0.0/12",
            "192.192.0.0/10",
            "193.0.0.0/8",
            "194.0.0.0/7",
            "196.0.0.0/6",
            "200.0.0.0/5",
            "208.0.0.0/4"
    );

    /**
     * Complement of EXCLUDED_V6 (fc00::/7, fe80::/10, ff00::/8) in ::/0,
     * used with VpnService.Builder.addRoute on Android 8–12 (API 26–32).
     */
    public static final List<InetNetwork> PUBLIC_V6 = parseAll(
            "::/1",
            "8000::/2",
            "c000::/3",
            "e000::/4",
            "f000::/5",
            "f800::/6",
            "fe00::/9",
            "fec0::/10"
    );

    private LanBypassRoutes() { }

    private static List<InetNetwork> parseAll(final String... cidrs) {
        final List<InetNetwork> list = new ArrayList<>(cidrs.length);
        for (final String cidr : cidrs) {
            try {
                list.add(InetNetwork.parse(cidr));
            } catch (final ParseException e) {
                throw new IllegalStateException("Invalid built-in CIDR: " + cidr, e);
            }
        }
        return Collections.unmodifiableList(list);
    }
}
