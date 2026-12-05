package io.github.sumirenokai.vesqen.build;

/**
 * Device tasks run on exactly one device. AGP uses every connected device when ANDROID_SERIAL is
 * unset, and splits it on commas and uses every device it lists, while the test phones are shared
 * with other work.
 */
public final class AndroidSerial {
    private AndroidSerial() {
    }

    /** Fails {@code taskName} unless {@code value} names one device. */
    public static void requireOne(String value, String taskName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                "Set ANDROID_SERIAL to one unshared device or emulator before " + taskName + " (baselineprofile/README.md).");
        }
        if (value.indexOf(',') >= 0) {
            throw new IllegalStateException("ANDROID_SERIAL lists more than one device (" + value + "); set it to one "
                + "unshared device or emulator before " + taskName + " (baselineprofile/README.md).");
        }
    }
}
