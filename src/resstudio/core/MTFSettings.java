package resstudio.core;

/** User-adjustable parameters of the slanted-edge analysis. */
public class MTFSettings {
    /** physical pixel pitch in millimetres; 0 = unknown (results stay in cycles/pixel) */
    public double pixelSizeMm = 0;
    /** sub-pixel bins per pixel when building the oversampled ESF (ISO 12233 uses 4) */
    public int oversample = 4;
    /** apply a Hamming window to the LSF before the Fourier transform */
    public boolean hammingWindow = true;
    /** divide out the transfer function of the discrete derivative */
    public boolean derivativeCorrection = true;
    /** highest frequency to evaluate, cycles/pixel */
    public double maxFrequency = 1.0;
    /** frequency step, cycles/pixel */
    public double frequencyStep = 0.0025;

    public MTFSettings copy() {
        MTFSettings s = new MTFSettings();
        s.pixelSizeMm = pixelSizeMm;
        s.oversample = oversample;
        s.hammingWindow = hammingWindow;
        s.derivativeCorrection = derivativeCorrection;
        s.maxFrequency = maxFrequency;
        s.frequencyStep = frequencyStep;
        return s;
    }
}
