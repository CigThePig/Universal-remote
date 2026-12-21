package dev.ross.remote

import org.junit.Assert.*
import org.junit.Test

class LabelsTest {
    @Test fun everyOwnerCheckHasANameAndAStep() {
        assertEquals(checks.size, checkSteps.size)
        val names = checks.map(::checkRes)
        assertEquals("each check has its own name", checks.size, names.toSet().size)
        assertEquals("each check has its own step", checks.size, checkSteps.toSet().size)
    }

    @Test fun onlyDigitsKeepTheirModelLabel() {
        Key.entries.forEach { key ->
            val digit = key.label.singleOrNull()?.isDigit() == true
            assertEquals(key.name, digit, key.res == null)
        }
    }

    @Test fun controllerTextFallsBackOutsideTheApp() {
        assertEquals("@string/${R.string.ctl_http} (404)", Texts.get(R.string.ctl_http, 404))
    }
}
