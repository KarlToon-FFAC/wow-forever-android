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
        assertEquals(0f, GyroController.tiltRadians(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, 1f), true), 0f)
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

/** Drives the real controller with synthetic sensor events for every supported tilt sensor. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class GyroVerticalZeroTest {
    private val sensorTypes = listOf(
        Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR,
        Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER,
    )
    private val z = floatArrayOf(0f, 0f, 1f)

    private class Rig(val controller: GyroController, val sensor: Sensor, val type: Int) {
        val sticks = mutableListOf<Triple<Float, Float, Boolean>>()
        var time = 1_000_000_000L
    }

    private fun rig(type: Int, rotation: Int = Surface.ROTATION_0, settings: GyroSettings = tilt()): Rig {
        val manager = org.mockito.kotlin.mock<android.hardware.SensorManager>()
        val sensor = org.mockito.kotlin.mock<Sensor>()
        org.mockito.kotlin.whenever(sensor.type).thenReturn(type)
        org.mockito.kotlin.whenever(manager.getDefaultSensor(type)).thenReturn(sensor)
        org.mockito.kotlin.whenever(manager.registerListener(
            org.mockito.kotlin.any<android.hardware.SensorEventListener>(), org.mockito.kotlin.any<Sensor>(), org.mockito.kotlin.any<Int>(),
        )).thenReturn(true)
        val display = org.mockito.kotlin.mock<android.view.Display>()
        org.mockito.kotlin.whenever(display.rotation).thenReturn(rotation)
        val windows = org.mockito.kotlin.mock<android.view.WindowManager>()
        org.mockito.kotlin.whenever(windows.defaultDisplay).thenReturn(display)
        val context = org.mockito.kotlin.mock<android.content.Context>()
        org.mockito.kotlin.whenever(context.getSystemService(android.content.Context.SENSOR_SERVICE)).thenReturn(manager)
        org.mockito.kotlin.whenever(context.getSystemService(android.content.Context.WINDOW_SERVICE)).thenReturn(windows)
        lateinit var rig: Rig
        val controller = GyroController(context, object : GyroController.Listener {
            override fun onGyroMouseDelta(x: Int, y: Int) {}
            override fun onGyroStick(x: Float, y: Float, rightStick: Boolean) { rig.sticks += Triple(x, y, rightStick) }
            override fun onGyroActiveChanged(active: Boolean) {}
        })
        rig = Rig(controller, sensor, type)
        controller.setSettings(settings)
        controller.setHasProfile(true)
        controller.onAttachedToWindow()
        return rig
    }

    private fun tilt(mode: Int = GyroSettings.MODE_LEFT_STICK, roll: Boolean = false) = GyroSettings(
        mode = mode, tiltSteeringEnabled = true, screenRollSteering = roll,
        tiltFullScaleDegrees = 30f, tiltDeadzoneDegrees = 2f,
    )

    private fun quaternionFor(up: FloatArray): FloatArray {
        // Rotation taking the device-frame vector `up` onto world Z; its third matrix row is `up`.
        val ax = up[1]; val ay = -up[0]
        val sinAngle = kotlin.math.hypot(ax, ay)
        val angle = kotlin.math.atan2(sinAngle, up[2])
        if (sinAngle < 1e-6f) return floatArrayOf(0f, 0f, 0f, if (up[2] > 0) 1f else 0f)
        val s = sin(angle / 2); val c = cos(angle / 2)
        return floatArrayOf(ax / sinAngle * s, ay / sinAngle * s, 0f, c)
    }

    /** Feeds one display-frame up vector (converted to device axes) and returns the stick x it produced. */
    private fun feed(rig: Rig, displayUp: FloatArray, rotation: Int = Surface.ROTATION_0): Float {
        val device = when (rotation) {
            Surface.ROTATION_90 -> floatArrayOf(-displayUp[1], displayUp[0], displayUp[2])
            Surface.ROTATION_180 -> floatArrayOf(-displayUp[0], -displayUp[1], displayUp[2])
            Surface.ROTATION_270 -> floatArrayOf(displayUp[1], -displayUp[0], displayUp[2])
            else -> displayUp
        }
        val values = when (rig.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> quaternionFor(device)
            else -> floatArrayOf(device[0] * 9.81f, device[1] * 9.81f, device[2] * 9.81f)
        }
        val repeats = if (rig.type == Sensor.TYPE_ACCELEROMETER) 150 else 1 // let the accel low-pass settle
        repeat(repeats) {
            val event = android.hardware.SensorEvent::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.newInstance(values.size)
            event.sensor = rig.sensor
            System.arraycopy(values, 0, event.values, 0, values.size)
            rig.time += 1_000_000_000L
            event.timestamp = rig.time
            rig.controller.onSensorChanged(event)
        }
        return rig.sticks.lastOrNull()?.first ?: 0f
    }

    /** Display-frame up for a phone pitched back [pitch]° from vertical, then twisted [roll]° (+ = right). */
    private fun pose(pitch: Double, roll: Double): FloatArray {
        val p = Math.toRadians(pitch); val r = Math.toRadians(roll)
        val a = cos(p); val b = sin(p)
        return floatArrayOf((-a * sin(r)).toFloat(), (a * cos(r)).toFloat(), b.toFloat())
    }

    @Test fun enablingGyroWhileTiltedStillDeflectsFromTheVerticalZero() {
        for (type in sensorTypes) for (pitch in listOf(0.0, 50.0)) {
            val leftOn = rig(type)
            assertTrue("type $type pitch $pitch", feed(leftOn, pose(pitch, -15.0)) < -0.1f) // 15° left, first sample
            val rightOn = rig(type)
            assertTrue(feed(rightOn, pose(pitch, 15.0)) > 0.1f)
        }
    }

    @Test fun uprightIsZeroAtAnyPitchAndNeverDriftsToTheEnablePose() {
        for (type in sensorTypes) for (roll in listOf(false, true)) {
            val mode = if (roll) GyroSettings.MODE_RIGHT_STICK else GyroSettings.MODE_LEFT_STICK
            for (pitch in listOf(0.0, 20.0, 45.0, 60.0)) {
                val rig = rig(type, settings = tilt(mode, roll))
                feed(rig, pose(pitch, 0.0))
                assertTrue("type $type roll $roll pitch $pitch", rig.sticks.all { it.first == 0f })
            }
            // Enabled 15° crooked, held there for a long time: still deflected, never re-centered.
            val rig = rig(type, settings = tilt(mode, roll))
            val first = feed(rig, pose(50.0, -15.0))
            repeat(5) { feed(rig, pose(50.0, -15.0)) }
            assertEquals(first, rig.sticks.last().first, 1e-6f)
            assertTrue(first < -0.1f)
            assertEquals(0f, feed(rig, pose(50.0, 0.0)), 0f)
        }
    }

    @Test fun plusAndMinusTwentyDegreesAreStrictMirrors() {
        for (type in sensorTypes) for (roll in listOf(false, true)) for (pitch in listOf(0.0, 30.0, 55.0)) {
            val mode = if (roll) GyroSettings.MODE_RIGHT_STICK else GyroSettings.MODE_LEFT_STICK
            val r = rig(type, settings = tilt(mode, roll))
            val right = feed(r, pose(pitch, 20.0))
            val left = feed(r, pose(pitch, -20.0))
            assertTrue("type $type roll $roll pitch $pitch", right > 0.2f)
            assertEquals(-right, left, 2e-4f)
        }
    }

    @Test fun verticalMeansUprightInEveryDisplayRotation() {
        for (rotation in listOf(Surface.ROTATION_0, Surface.ROTATION_90, Surface.ROTATION_180, Surface.ROTATION_270)) {
            for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_GAME_ROTATION_VECTOR)) {
                val r = rig(type, rotation)
                assertEquals(0f, feed(r, pose(45.0, 0.0), rotation), 0f)
                val right = feed(r, pose(45.0, 20.0), rotation)
                val left = feed(r, pose(45.0, -20.0), rotation)
                assertTrue(right > 0.1f)
                assertEquals(-right, left, 2e-4f)
            }
        }
    }

    @Test fun customCalibrationMovesZeroAndResetReturnsToVertical() {
        val custom = pose(40.0, -12.0) // user's comfortable crooked grip
        for (type in sensorTypes) {
            val calibrated = GyroSettings().withCalibration(custom, null).copy(
                mode = GyroSettings.MODE_LEFT_STICK, tiltSteeringEnabled = true,
            )
            val r = rig(type, settings = calibrated)
            assertEquals("type $type", 0f, feed(r, custom), 1e-6f)
            assertTrue(feed(r, pose(40.0, 0.0)) > 0.1f) // vertical is now off-center
            val rotated = { deg: Double -> floatArrayOf(custom[0], custom[1], custom[2]).let { v ->
                val a = Math.toRadians(deg).toFloat()
                floatArrayOf(v[0] * cos(a) - v[1] * sin(a), v[0] * sin(a) + v[1] * cos(a), v[2]) } }
            val plus = feed(r, rotated(20.0))
            val minus = feed(r, rotated(-20.0))
            assertEquals(-plus, minus, 2e-4f)
            // Reset: true vertical is zero again and the old custom pose deflects.
            r.controller.setSettings(calibrated.clearCalibration())
            assertEquals(0f, feed(r, pose(40.0, 0.0)), 0f)
            assertTrue(feed(r, custom) < -0.05f)
        }
    }

    @Test fun verticalTiltMath() {
        assertEquals(0f, GyroController.verticalTiltRadians(pose(0.0, 0.0), false), 0f)
        for (pitch in listOf(0.0, 35.0, 70.0)) {
            val plus = GyroController.verticalTiltRadians(pose(pitch, 20.0), false)
            val minus = GyroController.verticalTiltRadians(pose(pitch, -20.0), false)
            assertEquals(-plus, minus, 1e-6f)
            assertEquals(0f, GyroController.verticalTiltRadians(pose(pitch, 0.0), false), 1e-7f)
            assertEquals(rad(20.0), GyroController.verticalTiltRadians(pose(pitch, 20.0), true), 1e-5f)
        }
        // Phone flat: the wheel angle is undefined and reads 0 instead of jumping.
        assertEquals(0f, GyroController.verticalTiltRadians(floatArrayOf(0.1f, 0.05f, 0.99f), true), 0f)
    }


    // ---- Pitch-independent steering (t18u: slow at a normal 31° grip, exact only at 90°) ----

    /** Display-frame up for a phone pitched [alpha]° up from flat, wheel-tilted [roll]° (+ = right). */
    private fun grip(alpha: Double, roll: Double) = pose(90.0 - alpha, roll)

    private val userTilt = { calibrated: FloatArray? ->
        val base = GyroSettings(mode = GyroSettings.MODE_RIGHT_STICK, tiltSteeringEnabled = true,
            tiltFullScaleDegrees = 60f, tiltDeadzoneDegrees = 2f)
        if (calibrated == null) base else base.withCalibration(calibrated, null)
    }

    @Test fun steeringWheelTiltIsIdenticalAtEveryHoldingPitch() {
        val expected = (20f - 2f) / (60f - 2f)
        val neutrals = listOf(null, grip(31.0, 0.0), grip(31.0, -8.0))
        for (type in sensorTypes) for (neutral in neutrals) for (roll in listOf(false, true)) {
            val settings = userTilt(neutral).copy(screenRollSteering = roll)
            val offset = if (neutral === neutrals[2]) -8.0 else 0.0
            for (alpha in listOf(90.0, 60.0, 45.0, 31.0, 20.0)) {
                val r = rig(type, settings = settings)
                val right = feed(r, grip(alpha, offset + 20.0))
                val left = feed(r, grip(alpha, offset - 20.0))
                val label = "type $type neutral ${neutral?.toList()} roll $roll alpha $alpha"
                assertEquals(label, expected, right, 2e-4f)
                assertEquals(label, -right, left, 2e-4f)
            }
        }
    }

    @Test fun pitchingAloneNeverSteers() {
        for (type in sensorTypes) for (neutral in listOf(null, grip(31.0, 0.0))) {
            val r = rig(type, settings = userTilt(neutral))
            for (alpha in listOf(31.0, 50.0, 20.0, 75.0, 90.0, 16.0)) {
                assertEquals("type $type alpha $alpha", 0f, feed(r, grip(alpha, 0.0)), 0f)
            }
        }
        // Crooked calibrated grip: pitching about the grip's own horizontal axis keeps it centered.
        val crooked = grip(31.0, -8.0)
        for (alpha in listOf(20.0, 50.0, 70.0)) {
            assertEquals(0f, GyroController.tiltRadians(crooked, grip(alpha, -8.0), false), 1e-6f)
        }
    }

    @Test fun nearFlatFadesSmoothlyWithoutNaNOrJumps() {
        for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_GAME_ROTATION_VECTOR)) {
            for (neutral in listOf(null, grip(31.0, 0.0))) {
                val r = rig(type, settings = userTilt(neutral))
                var previous = Float.NaN
                var alpha = 25.0
                while (alpha >= 0.0) {
                    val x = feed(r, grip(alpha, 20.0))
                    assertTrue("alpha $alpha", x.isFinite())
                    if (alpha < 12.0) assertEquals("alpha $alpha", 0f, x, 0f)
                    if (!previous.isNaN()) {
                        assertTrue("monotonic at $alpha", x <= previous + 1e-6f)
                        assertTrue("jump at $alpha: $previous -> $x", previous - x < 0.12f)
                    }
                    previous = x
                    alpha -= 0.5
                }
            }
        }
        // Pure math: continuous fade, no NaN even at exactly flat or upside down.
        assertEquals(0f, GyroController.flatFade(GyroController.FLAT_FADE_START), 0f)
        assertEquals(1f, GyroController.flatFade(GyroController.FLAT_FADE_END), 0f)
        assertEquals(0f, GyroController.verticalTiltRadians(floatArrayOf(0f, 0f, 1f), false), 0f)
        assertEquals(0f, GyroController.tiltRadians(grip(31.0, 0.0), floatArrayOf(0f, 0f, -1f), false), 0f)
    }

    @Test fun oldAsinMeasureWasAttenuatedBySinPitch() {
        // Documents the reported bug: asin(-ux) gave asin(sin20°·sin31°) ≈ 10.1° for a 20° tilt.
        val up = grip(31.0, 20.0)
        assertEquals(10.15, Math.toDegrees(kotlin.math.asin(-up[0].toDouble())), 0.1)
        assertEquals(rad(20.0), GyroController.verticalTiltRadians(up, false), 1e-5f)
        assertEquals(rad(20.0), GyroController.verticalTiltRadians(grip(90.0, 20.0), false), 1e-5f)
    }

    private fun rad(d: Double) = Math.toRadians(d).toFloat()
}
