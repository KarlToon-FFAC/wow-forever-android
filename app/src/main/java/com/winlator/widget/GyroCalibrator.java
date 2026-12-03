package com.winlator.widget;

import androidx.annotation.Nullable;

/**
 * Averages a short still window into a neutral "up" vector (tilt sensors) and a zero-rate bias
 * (gyroscope). Pure math so it is independent of the Android sensor type that produced it.
 */
final class GyroCalibrator {
    enum Status { OK, MOVED, NO_DATA }

    static final class Result {
        final Status status;
        /** Device-frame unit up vector, or null when no tilt sensor reported. */
        @Nullable final float[] neutralUp;
        /** Raw device-axis gyroscope bias in rad/s, or null when no gyroscope reported. */
        @Nullable final float[] bias;

        Result(Status status, @Nullable float[] neutralUp, @Nullable float[] bias) {
            this.status = status;
            this.neutralUp = neutralUp;
            this.bias = bias;
        }

        boolean isOk() { return status == Status.OK; }
    }

    static final int MIN_SAMPLES = 5;
    /** Any single rate sample above ~20°/s means the phone was being moved. */
    static final float MAX_STILL_RATE = 0.35f;
    /** Any up-vector sample farther than this from the mean means the pose changed. */
    static final float MAX_STILL_TILT_DEGREES = 4f;
    static final float MAX_BIAS = 0.1f;

    private double upX, upY, upZ;
    private int upCount;
    private final java.util.ArrayList<float[]> ups = new java.util.ArrayList<>();
    private double rateX, rateY, rateZ;
    private int rateCount;
    private boolean moved;

    void addUp(float x, float y, float z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 1e-6) || !Double.isFinite(length)) return;
        float nx = (float)(x / length), ny = (float)(y / length), nz = (float)(z / length);
        upX += nx;
        upY += ny;
        upZ += nz;
        upCount++;
        ups.add(new float[]{nx, ny, nz});
    }

    void addRate(float x, float y, float z) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) return;
        if (Math.sqrt(x * x + y * y + z * z) > MAX_STILL_RATE) moved = true;
        rateX += x;
        rateY += y;
        rateZ += z;
        rateCount++;
    }

    Result result() {
        float[] neutral = null;
        if (upCount >= MIN_SAMPLES) {
            double length = Math.sqrt(upX * upX + upY * upY + upZ * upZ);
            if (length > 1e-6) {
                neutral = new float[]{(float)(upX / length), (float)(upY / length), (float)(upZ / length)};
                double cosLimit = Math.cos(Math.toRadians(MAX_STILL_TILT_DEGREES));
                for (float[] up : ups) {
                    if (up[0] * neutral[0] + up[1] * neutral[1] + up[2] * neutral[2] < cosLimit) {
                        moved = true;
                        break;
                    }
                }
            }
        }
        float[] bias = null;
        if (rateCount >= MIN_SAMPLES) {
            bias = new float[]{(float)(rateX / rateCount), (float)(rateY / rateCount), (float)(rateZ / rateCount)};
            for (float b : bias) {
                if (Math.abs(b) > MAX_BIAS) moved = true;
            }
        }
        if (moved) return new Result(Status.MOVED, null, null);
        if (neutral == null && bias == null) return new Result(Status.NO_DATA, null, null);
        return new Result(Status.OK, neutral, bias);
    }
}
