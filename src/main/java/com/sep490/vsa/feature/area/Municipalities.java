package com.sep490.vsa.feature.area;

import java.util.Optional;

/**
 * The municipality a point in Japan lies in, as its official 5-digit code ("13121" = Adachi-ku, Tokyo; a ward of a
 * designated city has its own, "14104" = Naka-ku, Yokohama). {@link AreaService} turns it into an area; empty when the
 * point lies in no municipality (the sea, outside Japan) or the service cannot answer, and then the area falls back
 * to the nearest representative point.
 */
@FunctionalInterface
public interface Municipalities {

    Optional<String> codeAt(double lat, double lng);

    /** Never answers (tests, {@code app.areas.gsi.enabled=false}): every area comes from the nearest point. */
    Municipalities NONE = (lat, lng) -> Optional.empty();
}
