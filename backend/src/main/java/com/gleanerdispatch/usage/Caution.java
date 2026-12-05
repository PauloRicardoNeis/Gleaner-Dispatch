package com.gleanerdispatch.usage;

/**
 * How careful the app is with one plan's leftover quota. Set per plan in config/plans.yaml
 * under {@code caution:}; used by the forecast (see forecast.SpendableRule).
 *
 * @param percentile     which forecast percentile to trust: 10 = careful (9 times out of 10 the
 *                       real leftover is at least this big), 50 = the middle guess
 * @param startReserve   percent of the window kept back for the owner at the start of a window
 * @param floor          percent still kept back right at the reset; the reserve slides from
 *                       {@code startReserve} down to this
 * @param protectedHours nothing is spendable in the last this-many hours before a reset; 0 = off
 */
public record Caution(double percentile, double startReserve, double floor, double protectedHours) {

    /** Used for any setting that plans.yaml leaves out. */
    public static final Caution DEFAULT = new Caution(10, 20, 10, 0);

    public Caution {
        if (percentile < 0 || percentile > 100) {
            throw new IllegalArgumentException("caution.percentile must be between 0 and 100, got " + percentile);
        }
        if (startReserve < 0 || startReserve > 100 || floor < 0 || floor > 100) {
            throw new IllegalArgumentException("caution.start-reserve and caution.floor must be between 0 and 100");
        }
        if (protectedHours < 0) {
            throw new IllegalArgumentException("caution.protected-hours must not be negative, got " + protectedHours);
        }
    }
}
