package com.sep490.vsa.feature.work.calc;

/**
 * How the minutes of a shift are put on Japan dates (BR-W03). No official text says which date a shift that crosses
 * midnight belongs to for the immigration limits, so the rules are evaluated both ways and the worse result counts.
 * <ul>
 *   <li>{@link #SPLIT}: cut at 00:00, each date gets the minutes of its part; the break is shared in proportion to the
 *       parts' lengths (largest remainder, the earlier date wins a tie), so the parts add up to the shift's minutes.</li>
 *   <li>{@link #START_DAY}: every minute on the start date (Labour Standards Act practice: one continuous shift belongs
 *       to the day it started; 通達 昭和63年基発第1号, UNVERIFIED on 2026-12-15).</li>
 * </ul>
 */
public enum Allocation {
    SPLIT,
    START_DAY
}
