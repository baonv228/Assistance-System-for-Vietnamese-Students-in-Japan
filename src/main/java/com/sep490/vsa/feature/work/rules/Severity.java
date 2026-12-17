package com.sep490.vsa.feature.work.rules;

/**
 * Level of a warning (BR-W06), lowest first. INFO is a reminder (Labour Standards Act, an UNVERIFIED reading) and never
 * sets the page's status; the status is the worst of the other levels, NORMAL when there is none.
 */
public enum Severity {
    NORMAL,
    INFO,
    WARNING,
    LIMIT_REACHED,
    LIMIT_EXCEEDED;

    /** False for INFO: reminders never change the status. */
    public boolean countsForStatus() {
        return this != INFO;
    }

    /** The higher of the two (by declaration order). */
    public static Severity worse(Severity a, Severity b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
