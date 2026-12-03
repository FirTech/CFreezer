package nep.timeline.cfreezer.shared.util;

/**
 * Decides whether an application is frozen right now, given both sources of truth.
 *
 * <p>The ledger ({@code AppRecord.frozen}) and the kernel cgroup can disagree, and the disagreement
 * is never symmetric:
 *
 * <ul>
 *   <li>ledger true, kernel false -- a stale claim; the platform thawed behind our back or the
 *       writes did not land. Re-freezing is safe, so this direction only costs a repair.</li>
 *   <li>ledger false, kernel true -- an orphan freeze. The record was reset when the last tracked
 *       process died, but the uid cgroup stayed frozen, so the next start lands inside a frozen
 *       cgroup: a white screen that a force stop cannot clear.</li>
 * </ul>
 *
 * <p>Every path that protects the user (launch, foreground, wakelock, keepalive, broadcast
 * exemption, verification) must therefore treat either source as "frozen"; consulting the ledger
 * alone turns the second case into a permanent hang. The reverse direction -- a caller skipping
 * work because nothing is frozen -- is harmless, so failing open here is always the safe side.
 */
public final class FreezeStatePolicy {
    private FreezeStatePolicy() {
    }

    /**
     * @param ledgerFrozen    {@code AppRecord.isFrozen()} as recorded by the freeze machinery
     * @param uidScopeFrozen  whether a uid-scoped cgroup still holds a freeze
     */
    public static boolean shouldTreatAsFrozen(boolean ledgerFrozen, boolean uidScopeFrozen) {
        return ledgerFrozen || uidScopeFrozen;
    }

    /**
     * Whether a record whose last process just died still owes the kernel a thaw.
     *
     * <p>Only the cgroup can answer this: the ledger may already have been reset (which is how the
     * orphan freeze was created in the first place), and a freeze that nobody records still stops
     * the next launch. Both sources are therefore consulted, and a true answer means "write the
     * thaw", not "the ledger is stale".
     */
    public static boolean shouldReleaseOnEmptyRecord(boolean ledgerFrozen, boolean uidScopeFrozen) {
        return ledgerFrozen || uidScopeFrozen;
    }
}
