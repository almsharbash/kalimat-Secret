package com.sirr.vault

import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the launcher-visible activity list, including any synthetic App-info entry. */
@RunWith(AndroidJUnit4::class)
class LauncherHidingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alias = ComponentName(context.packageName, "${context.packageName}.LauncherAlias")
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    private fun setState(state: Int) {
        context.packageManager.setComponentEnabledSetting(
            alias, state, PackageManager.DONT_KILL_APP
        )
    }

    private fun entriesCount(): Int =
        launcherApps.getActivityList(context.packageName, Process.myUserHandle()).size

    private fun awaitEntries(expected: Int) {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (entriesCount() == expected) return
            SystemClock.sleep(100)
        }
        assertEquals("LauncherApps activity count did not settle", expected, entriesCount())
    }

    @After
    fun restoreLauncherAlias() {
        setState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        awaitEntries(1)
    }

    @Test
    fun hidingRemovesLauncherAndRestoreMakesItVisibleAgain() {
        setState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        awaitEntries(1)

        setState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        awaitEntries(0)

        // The private widget entry point must remain explicitly resolvable.
        assertNotNull(
            context.packageManager.resolveActivity(
                Intent(context, TapGateActivity::class.java),
                PackageManager.MATCH_DISABLED_COMPONENTS
            )
        )

        setState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        awaitEntries(1)
    }
}
