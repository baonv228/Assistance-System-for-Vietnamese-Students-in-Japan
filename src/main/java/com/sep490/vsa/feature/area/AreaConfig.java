package com.sep490.vsa.feature.area;

import com.sep490.vsa.feature.place.ApiUsageCounter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Where the area of a place comes from: the municipality GSI's reverse geocoder names
 * ({@code app.areas.gsi.enabled=true}, the default) with the nearest representative point when it cannot answer, or
 * the nearest point only (off; every test runs so: no test calls the internet).
 */
@Configuration
public class AreaConfig {

    private static final Logger log = LoggerFactory.getLogger(AreaConfig.class);

    @Bean
    public Municipalities municipalities(
            @Value("${app.areas.gsi.enabled:true}") boolean enabled,
            @Value("${app.areas.gsi.url:https://mreversegeocoder.gsi.go.jp/reverse-geocoder/LonLatToAddress}") String url,
            @Value("${app.places.osm.user-agent:SenpaiOi/1.0 (ASVSJ, FPT University SEP490 project)}") String userAgent,
            ApiUsageCounter usage) {
        if (!enabled) {
            log.warn("app.areas.gsi.enabled=false: places get the area with the nearest representative point "
                    + "(may be the neighbour near a border).");
            return Municipalities.NONE;
        }
        return new GsiMunicipalities(url, userAgent, usage);
    }
}
