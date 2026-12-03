package com.winlator.widget

import android.hardware.Sensor
import android.view.Surface
import app.gamenative.data.GyroSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class GyroCalibrationTest {
    private fun rad(d: Double) = Math.toRadians(d).toFloat()

    /** Rotate [v] by [deg] about unit [axis] (Rodrigues). */
    private fun rotate(v: FloatArray, axis: FloatArray, deg: Double): FloatArray {
        val a = Math.toRadians(deg); val c = cos(a); val s = sin(a)
        val (kx, ky, kz) = Triple(axis[0].toDouble(), axis[1].toDouble(), axis[2].toDouble())
        val dot = kx * v[0] + ky * v[1] + kz * v[2]
        val cx = ky * v[2] - kz * v[1]; val cy = kz * v[0] - kx * v[2]; val cz = kx * v[1] - ky * v[0]
        return floatArrayOf((v[0] * c + cx * s + kx * dot * (1 - c)).toFloat(),
            (v[1] * c + cy * s + ky * dot * (1 - c)).toFloat(),
            (v[2] * c + cz * s + kz * dot * (1 - c)).toFloat())
    }

    @Test fun calibratedCrookedGripGivesStrictlySymmetricScreenRoll() {
        // Grip held 12° crooked and pitched 55°: that pose is the calibrated center.
        val neutral = rotate(floatArrayOf(0f, sin(rad(55.0)), cos(rad(55.0))), floatArrayOf(0f, 0f, 1f), 12.0)
        for (delta in listOf(3.0, 10.0, 20.0, 35.0)) {
            val left = GyroController.tiltRadians(neutral, rotate(neutral, floatArrayOf(0f, 0f, 1f), delta), true)
            val right = GyroController.tiltRadians(neutral, rotate(neutral, floatArrayOf(0f, 0f, 1f), -delta), true)
            assertEquals(-left, right, 1e-5f)
            assertEquals(rad(delta), abs(left), 1e-4f)
            val sl = GyroController.tiltAngleToStick(left, 0f, 30f, 2f, false)
            val sr = GyroController.tiltAngleToStick(right, 0f, 30f, 2f, false)
            assertEquals(-sl, sr, 1e-6f)
        }
    }

    @Test fun calibratedCrookedGripGivesStrictlySymmetricRollAboutAnyAxisInTheGripPlane() {
        val z = floatArrayOf(0f, 0f, 1f)
        val neutral = rotate(floatArrayOf(0f, sin(rad(50.0)), cos(rad(50.0))), z, -9.0)
        // Corrected "up" axis of the grip, plus the steering axis and an axis in between.
        val gripUp = rotate(floatArrayOf(0f, 1f, 0f), z, -9.0)
        val between = floatArrayOf((gripUp[0] + 0f) / 1.4142f, gripUp[1] / 1.4142f, 1f / 1.4142f)
        for (axis in listOf(gripUp, z, between)) {
            for (delta in listOf(5.0, 15.0, 25.0)) {
                val plus = GyroController.tiltRadians(neutral, rotate(neutral, axis, delta), false)
                val minus = GyroController.tiltRadians(neutral, rotate(neutral, axis, -delta), false)
                assertTrue(abs(plus) > 1e-3f)
                assertEquals(-plus, minus, 1e-5f)
            }
        }
        assertEquals(0f, GyroController.tiltRadians(neutral, neutral, false), 1e-6f)
        // Pitching the phone toward/away from you never steers.
        val pitched = rotate(neutral, rotate(floatArrayOf(1f, 0f, 0f), z, -9.0), 20.0)
        assertEquals(0f, GyroController.tiltRadians(neutral, pitched, false), 1e-5f)
    }

    @Test fun oldEulerRollMinusCapturedCenterWasAsymmetric() {
        // Reproduces the reported bug: center captured while the grip was 10° crooked.
        val z = floatArrayOf(0f, 0f, 1f)
        val neutral = rotate(floatArrayOf(0f, sin(rad(60.0)), cos(rad(60.0))), z, 10.0)
        fun oldRoll(u: FloatArray) = kotlin.math.atan2(-u[0], u[2])
        val left = oldRoll(rotate(neutral, z, 20.0)) - oldRoll(neutral)
        val right = oldRoll(rotate(neutral, z, -20.0)) - oldRoll(neutral)
        assertNotEquals(abs(left), abs(right), rad(3.0))
        val newLeft = GyroController.tiltRadians(neutral, rotate(neutral, z, 20.0), false)
        val newRight = GyroController.tiltRadians(neutral, rotate(neutral, z, -20.0), false)
        assertEquals(abs(newLeft), abs(newRight), 1e-5f)
    }

    @Test fun screenRollSignMatchesQuaternionTwistAndDisplayRotation() {
        // Clockwise 20° from an upright portrait grip turns right, like screenRollRadians.
        val neutral = floatArrayOf(0f, 1f, 0f)
        val clockwise = rotate(neutral, floatArrayOf(0f, 0f, 1f), 20.0)
        assertEquals(rad(20.0), GyroController.tiltRadians(neutral, clockwise, true), 1e-5f)
        val out = FloatArray(3)
        GyroController.toDisplayFrame(floatArrayOf(1f, 2f, 3f), Surface.ROTATION_90, out)
        assertEquals(listOf(2f, -1f, 3f), out.toList())
        GyroController.toDisplayFrame(floatArrayOf(1f, 2f, 3f), Surface.ROTATION_270, out)
        assertEquals(listOf(-2f, 1f, 3f), out.toList())
        // Flat phone: gravity along the screen normal cannot express screen roll.
        assertTrue(GyroController.tiltRadians(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, 1f), true).isNaN())
    }

    @Test fun rotationVectorAndGravitySensorsAgreeOnUp() {
        // 30° about device X (screen pitched back): up = (0, sin30, cos30).
        val half = Math.toRadians(15.0)
        val rv = floatArrayOf(sin(half).toFloat(), 0f, 0f, cos(half).toFloat())
        val fromRv = FloatArray(3)
        assertTrue(GyroController.deviceUpFromRotationVector(rv, fromRv))
        assertEquals(0f, fromRv[0], 1e-5f)
        assertEquals(0.5f, fromRv[1], 1e-5f)
        assertEquals(cos(rad(30.0)), fromRv[2], 1e-5f)
        val threeComponent = FloatArray(3)
        assertTrue(GyroController.deviceUpFromRotationVector(rv.copyOf(3), threeComponent))
        assertEquals(fromRv.toList(), threeComponent.toList())
        val extractor = GyroController.UpExtractor()
        val fromGravity = FloatArray(3)
        assertTrue(extractor.extract(Sensor.TYPE_GRAVITY, floatArrayOf(0f, 4.903f, 8.492f), fromGravity))
        for (i in 0..2) assertEquals(fromRv[i], fromGravity[i], 1e-3f)
        val fromAccel = FloatArray(3)
        assertTrue(extractor.extract(Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 4.903f, 8.492f), fromAccel))
        for (i in 0..2) assertEquals(fromRv[i], fromAccel[i], 1e-3f)
        assertTrue(!extractor.extract(Sensor.TYPE_GYROSCOPE, floatArrayOf(1f, 2f, 3f), fromAccel))
    }

    @Test fun calibratorAveragesStillPoseAndBiasAndRejectsMotion() {
        val calibrator = GyroCalibrator()
        repeat(20) {
            calibrator.addUp(0.01f * (it % 3 - 1), 0.8f, 0.6f)
            calibrator.addRate(0.004f, -0.002f, 0.001f)
        }
        val result = calibrator.result()
        assertEquals(GyroCalibrator.Status.OK, result.status)
        assertNotNull(result.neutralUp)
        assertEquals(0.8f, result.neutralUp!![1], 1e-3f)
        assertEquals(0.004f, result.bias!![0], 1e-6f)
        assertEquals(-0.002f, result.bias!![1], 1e-6f)

        val moving = GyroCalibrator()
        repeat(20) { moving.addUp(0f, 0.8f, 0.6f); moving.addRate(if (it == 7) 1f else 0f, 0f, 0f) }
        assertEquals(GyroCalibrator.Status.MOVED, moving.result().status)
        val tilted = GyroCalibrator()
        repeat(10) { tilted.addUp(0f, 0.8f, 0.6f) }
        repeat(10) { tilted.addUp(0.3f, 0.75f, 0.6f) }
        assertEquals(GyroCalibrator.Status.MOVED, tilted.result().status)

        val tiltOnly = GyroCalibrator()
        repeat(10) { tiltOnly.addUp(0f, 0f, 9.8f) }
        assertNull(tiltOnly.result().bias)
        assertEquals(GyroCalibrator.Status.NO_DATA, GyroCalibrator().result().status)
    }

    @Test fun calibrationSurvivesNormalizationAndRejectsGarbage() {
        val settings = GyroSettings().withCalibration(floatArrayOf(0f, 3f, 4f), floatArrayOf(0.01f, -0.02f, 0f))
        assertTrue(settings.neutralCalibrated && settings.biasCalibrated)
        assertEquals(0.6f, settings.neutralUpY, 1e-6f)
        assertEquals(0.8f, settings.neutralUpZ, 1e-6f)
        val bad = GyroSettings(neutralCalibrated = true, neutralUpX = Float.NaN, biasCalibrated = true, gyroBiasX = 1f).normalized()
        assertTrue(!bad.neutralCalibrated && !bad.biasCalibrated)
        assertTrue(!settings.clearCalibration().isCalibrated)
        val reset = settings.copyCalibrationTo(GyroSettings(mode = GyroSettings.MODE_LEFT_STICK))
        assertEquals(GyroSettings.MODE_LEFT_STICK, reset.mode)
        assertEquals(settings.neutralUpZ, reset.neutralUpZ, 0f)
    }
}
