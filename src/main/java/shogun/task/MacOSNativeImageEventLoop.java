package shogun.task;

import org.slf4j.Logger;
import shogun.logging.LoggerFactory;
import shogun.sdk.Platform;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class MacOSNativeImageEventLoop {
    private final static Logger logger = LoggerFactory.getLogger();
    private static volatile long mediator;
    private static volatile Method stopRunLoop;

    private MacOSNativeImageEventLoop() {
    }

    static boolean shouldRun(boolean macOS, String imageCode) {
        return macOS && "runtime".equals(imageCode);
    }

    public static void runIfRequired() {
        if (!shouldRun(Platform.isMac, System.getProperty("org.graalvm.nativeimage.imagecode"))) {
            return;
        }

        try {
            Class<?> toolkitClass = Class.forName("sun.lwawt.macosx.LWCToolkit");
            Method createMediator = toolkitClass.getDeclaredMethod("createAWTRunLoopMediator");
            Method doRunLoop = toolkitClass.getDeclaredMethod("doAWTRunLoop", long.class, boolean.class);
            Method stopRunLoopMethod = toolkitClass.getDeclaredMethod("stopAWTRunLoop", long.class);
            createMediator.setAccessible(true);
            doRunLoop.setAccessible(true);
            stopRunLoopMethod.setAccessible(true);

            long runLoopMediator = ((Number) createMediator.invoke(null)).longValue();
            if (runLoopMediator == 0) {
                throw new IllegalStateException("Could not create the macOS AWT run-loop mediator.");
            }
            stopRunLoop = stopRunLoopMethod;
            mediator = runLoopMediator;
            logger.info("Starting macOS AWT run loop for Native Image.");
            doRunLoop.invoke(null, runLoopMediator, true);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e instanceof InvocationTargetException invocation && invocation.getCause() != null
                    ? invocation.getCause()
                    : e;
            logger.error("Could not start the macOS AWT run loop for Native Image.", cause);
            throw new IllegalStateException("Could not start the macOS AWT run loop for Native Image.", cause);
        } finally {
            mediator = 0;
            stopRunLoop = null;
        }
    }

    static void stop() {
        long currentMediator = mediator;
        Method stopMethod = stopRunLoop;
        if (currentMediator == 0 || stopMethod == null) {
            return;
        }

        try {
            stopMethod.invoke(null, currentMediator);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e instanceof InvocationTargetException invocation && invocation.getCause() != null
                    ? invocation.getCause()
                    : e;
            logger.error("Could not stop the macOS AWT run loop for Native Image.", cause);
        }
    }
}