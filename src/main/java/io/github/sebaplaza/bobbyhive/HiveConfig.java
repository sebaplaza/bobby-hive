package io.github.sebaplaza.bobbyhive;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Properties;

/** User settings, in config/bobbyhive.properties. The Mod Menu screen changes them. */
public final class HiveConfig {
    private static final Logger LOG = LoggerFactory.getLogger("bobbyhive");
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("bobbyhive.properties");

    public static final boolean DEFAULT_ENABLED = true;
    public static final int DEFAULT_SHARE_RATE = 100;
    public static final int DEFAULT_SEND_RATE = 100;
    public static final int DEFAULT_RADIUS_FACTOR = 2;

    /** Off: no sharing, no requests, no answers. Bobby keeps working as usual. */
    public static volatile boolean enabled = DEFAULT_ENABLED;
    /** Chunks per second we share in real time, as the server sends them. */
    public static volatile int shareRate = DEFAULT_SHARE_RATE;
    /** Chunks per second we send to one peer that asks for chunks. */
    public static volatile int sendRate = DEFAULT_SEND_RATE;
    /** We ask peers for missing chunks up to this many times our render distance. */
    public static volatile int radiusFactor = DEFAULT_RADIUS_FACTOR;

    private HiveConfig() {}

    static void load() {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(FILE)) {
            p.load(in);
        } catch (NoSuchFileException e) {
            return; // defaults
        } catch (IOException e) {
            LOG.warn("Cannot read {}, using defaults", FILE, e);
            return;
        }
        enabled = Boolean.parseBoolean(p.getProperty("enabled", String.valueOf(DEFAULT_ENABLED)));
        shareRate = intProp(p, "shareRate", DEFAULT_SHARE_RATE, 1, 1000);
        sendRate = intProp(p, "sendRate", DEFAULT_SEND_RATE, 1, 2000);
        radiusFactor = intProp(p, "radiusFactor", DEFAULT_RADIUS_FACTOR, 1, 4);
    }

    public static void save() {
        Properties p = new Properties();
        p.setProperty("enabled", String.valueOf(enabled));
        p.setProperty("shareRate", String.valueOf(shareRate));
        p.setProperty("sendRate", String.valueOf(sendRate));
        p.setProperty("radiusFactor", String.valueOf(radiusFactor));
        try (OutputStream out = Files.newOutputStream(FILE)) {
            p.store(out, "Bobby Hive");
        } catch (IOException e) {
            LOG.warn("Cannot save {}", FILE, e);
        }
    }

    private static int intProp(Properties p, String name, int def, int min, int max) {
        try {
            return Math.clamp(Integer.parseInt(p.getProperty(name, String.valueOf(def)).trim()), min, max);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
