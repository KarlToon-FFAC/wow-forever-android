package com.winlator.container

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VolumeModeShiftSettingTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun volumeMappingIsOptInAndCanBeDisabledAcrossRestarts() {
        val container = Container("test").apply { rootDir = temp.root }
        assertFalse(container.isVolumeModeShiftEnabled)
        container.isVolumeModeShiftEnabled = true
        container.saveData()
        fun reload() = Container("test").apply {
            rootDir = temp.root
            loadData(JSONObject(configFile.readText()))
        }

        val restored = reload()
        assertTrue(restored.isVolumeModeShiftEnabled)
        restored.isVolumeModeShiftEnabled = false
        restored.saveData()
        assertFalse(reload().isVolumeModeShiftEnabled)
    }
}
