package com.sirr.vault

import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Asks LauncherApps, the API launchers use, what would appear in the app drawer. */
@RunWith(AndroidJUnit4::class)
class LauncherHidingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alias = ComponentName(context.packageName, "com.sirr.vault.LauncherAlias")

    private fun setState(state: Int) = context.packageManager
        .setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)

    private fun entries() = context.getSystemService(LauncherApps::class.java)
        .getActivityList(context.packageName, Process.myUserHandle()).size

    @After
    fun restore() = setState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)

    @Test
    fun hideAndRestoreRepeatedly() {
        repeat(3) {
            setState(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            assertEquals(1, entries())
            setState(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            // Zero also proves that no synthetic "App info" entry replaced the alias.
            assertEquals(0, entries())
            assertNotNull(
                context.packageManager.resolveActivity(
                    Intent(context, TapGateActivity::class.java), 0
                )
            )
        }
    }
}
