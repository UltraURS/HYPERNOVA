// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.packageinstaller;

import java.lang.reflect.Field;
import org.junit.Test;
import static org.junit.Assert.*;

public class PackageInstallerHookTest {
    private static final class Task {
        private int r;
    }

    private static int modeAfterCallback(int mode, int status) throws ReflectiveOperationException {
        Task task = new Task();
        task.r = mode;
        Field field = Task.class.getDeclaredField("r");
        field.setAccessible(true);
        PackageInstallerHook.requireConfirmation(field, task, status);
        return task.r;
    }

    @Test public void localParamsReadyRestoresNormalConfirmation() throws ReflectiveOperationException {
        assertEquals(0, modeAfterCallback(2, 4));
        assertEquals(0, modeAfterCallback(0, 4));
    }

    @Test public void unrelatedModesAndEventsAreUntouched() throws ReflectiveOperationException {
        assertEquals(1, modeAfterCallback(1, 4));
        assertEquals(3, modeAfterCallback(3, 4));
        assertEquals(2, modeAfterCallback(2, 3));
        assertEquals(2, modeAfterCallback(2, 5));
    }
}
