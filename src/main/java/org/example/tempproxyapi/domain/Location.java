package org.example.tempproxyapi.domain;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Geographic location coordinates")
public record Location(
        @Schema(description = "Latitude (-90 to 90)", example = "52.52")
        double lat,
        
        @Schema(description = "Longitude (-180 to 180)", example = "13.41")
        double lon
) {}
