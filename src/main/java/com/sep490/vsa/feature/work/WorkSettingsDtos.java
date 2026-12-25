package com.sep490.vsa.feature.work;

/** JSON of the settings of "Sổ làm thêm" (contract §8). */
public final class WorkSettingsDtos {

    private WorkSettingsDtos() {
    }

    /** {@code GET|PUT /api/me/work/settings}. */
    public record Settings(boolean alertsEnabled) {
    }
}
