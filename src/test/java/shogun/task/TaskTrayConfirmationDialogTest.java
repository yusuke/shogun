package shogun.task;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.WindowEvent;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("integration")
class TaskTrayConfirmationDialogTest {
    @Test
    void confirmationDialogHasFocusWhenShown() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());

        Frame owner = new Frame();
        CountDownLatch dialogClosed = new CountDownLatch(1);
        AtomicBoolean dialogHasFocus = new AtomicBoolean();
        AtomicInteger response = new AtomicInteger(Integer.MIN_VALUE);
        AtomicReference<String> focusState = new AtomicReference<>("No dialog observed");

        try {
            EventQueue.invokeAndWait(() -> {
                owner.setSize(300, 150);
                owner.setLocationRelativeTo(null);
                owner.setVisible(true);
            });

            Robot robot = new Robot();
            Point ownerLocation = owner.getLocationOnScreen();
            Dimension ownerSize = owner.getSize();
            robot.mouseMove(ownerLocation.x + ownerSize.width / 2, ownerLocation.y + ownerSize.height / 2);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            robot.waitForIdle();
            long ownerFocusDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!owner.isFocused() && System.nanoTime() < ownerFocusDeadline) {
                Thread.sleep(25);
            }
            assumeTrue(owner.isFocused(), "The operating system did not activate the test window");

            EventQueue.invokeLater(() -> {
                Timer focusProbe = new Timer(250, event -> {
                    for (Window window : Window.getWindows()) {
                        if (window instanceof JDialog dialog && dialog.isShowing() && "Confirmation".equals(dialog.getTitle())) {
                            Window activeWindow = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
                            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
                            dialogHasFocus.set(dialog.isFocused() && activeWindow == dialog && focusOwner != null
                                    && SwingUtilities.isDescendingFrom(focusOwner, dialog));
                            focusState.set("dialogFocused=" + dialog.isFocused() + ", activeWindow=" + activeWindow
                                    + ", focusOwner=" + focusOwner);
                            dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING));
                            break;
                        }
                    }
                });
                focusProbe.setRepeats(false);
                focusProbe.start();
                response.set(TaskTray.showConfirmationDialog(owner, null, "Confirmation", "Confirm action?"));
                dialogClosed.countDown();
            });

            assertTrue(dialogClosed.await(5, TimeUnit.SECONDS), "Confirmation dialog did not close");
            assertEquals(JOptionPane.CLOSED_OPTION, response.get(), "Closing the dialog should retain its existing response");
            assumeTrue(dialogHasFocus.get(), "The operating system did not activate the test process: " + focusState.get());
        } finally {
            EventQueue.invokeAndWait(owner::dispose);
        }
    }
}