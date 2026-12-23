package com.gtnewhorizons.angelica.rendering.celeritas;

/**
 * Local copy of Celeritas' {@code ColorMixer.mix}. Keeping this in Angelica avoids loading
 * {@code org.embeddedt.embeddium.api.util.ColorMixer} lazily on chunk-builder worker threads,
 * where a failed LaunchClassLoader transform used to leave the Iris pipeline in a bad state.
 */
final class BiomeColorMix {
    private static final int CHANNEL_MASK = 0x00FF00FF;
    private static final int ROUNDING_BIAS = 0x00800080;

    private BiomeColorMix() {}

    static int mix(int colorA, int colorB, float t) {
        final int weightA = (int) (t * 256.0f);
        final int weightB = 256 - weightA;
        final int aRed = colorA & CHANNEL_MASK;
        final int bRed = colorB & CHANNEL_MASK;
        final int aGreen = (colorA >> 8) & CHANNEL_MASK;
        final int bGreen = (colorB >> 8) & CHANNEL_MASK;
        final int red = (((aRed * weightA) + (bRed * weightB) + ROUNDING_BIAS) >> 8) & CHANNEL_MASK;
        final int green = (((aGreen * weightA) + (bGreen * weightB) + ROUNDING_BIAS) >> 8) & CHANNEL_MASK;
        return red | (green << 8);
    }
}
