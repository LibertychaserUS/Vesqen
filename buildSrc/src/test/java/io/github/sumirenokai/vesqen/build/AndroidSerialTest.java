package io.github.sumirenokai.vesqen.build;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AndroidSerialTest {
    @Test
    public void oneSerialPasses() {
        AndroidSerial.requireOne("emulator-5554", "uninstallAll");
        AndroidSerial.requireOne("10AD5B1E2F000123", "connectedGithubNonMinifiedReleaseAndroidTest");
    }

    @Test
    public void unsetOrBlankFails() {
        for (String value : new String[] {null, "", "  "}) {
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> AndroidSerial.requireOne(value, "uninstallAll"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("uninstallAll"));
        }
    }

    @Test
    public void aCommaSeparatedListFailsBecauseAgpUsesEveryListedDevice() {
        for (String value : new String[] {"emulator-5554,emulator-5556", "emulator-5554,", ",emulator-5554"}) {
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> AndroidSerial.requireOne(value, "uninstallAll"));
            assertTrue(failure.getMessage(), failure.getMessage().contains("more than one device"));
        }
    }
}
