package shogun.task;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MacOSNativeImageEventLoopTest {
    @Test
    void runsOnlyForMacOSNativeImageRuntime() {
        assertAll(
                () -> assertTrue(MacOSNativeImageEventLoop.shouldRun(true, "runtime")),
                () -> assertFalse(MacOSNativeImageEventLoop.shouldRun(false, "runtime")),
                () -> assertFalse(MacOSNativeImageEventLoop.shouldRun(true, "buildtime")),
                () -> assertFalse(MacOSNativeImageEventLoop.shouldRun(true, null))
        );
    }
}