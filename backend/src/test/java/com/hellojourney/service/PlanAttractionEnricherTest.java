package com.hellojourney.service;

import com.hellojourney.model.entity.Attraction;
import com.hellojourney.model.entity.DayPlan;
import com.hellojourney.model.entity.Location;
import com.hellojourney.model.entity.TripPlan;
import com.hellojourney.model.vo.AttractionImageResult;
import com.hellojourney.model.vo.POIInfo;
import com.hellojourney.service.image.AttractionImageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlanAttractionEnricherTest {

    @Mock
    private MapDispatcher mapDispatcher;

    @Mock
    private AttractionImageService attractionImageService;

    @InjectMocks
    private PlanAttractionEnricher enricher;

    private TripPlan planWith(Attraction attraction) {
        DayPlan day = DayPlan.builder()
                .date("2026-12-15")
                .city("杭州")
                .attractions(new ArrayList<>(List.of(attraction)))
                .build();
        return TripPlan.builder()
                .city("杭州")
                .cities(List.of("杭州"))
                .days(new ArrayList<>(List.of(day)))
                .build();
    }

    @Test
    void enrich_matchesPoiAndFillsIdCoordinatesAndImage() {
        Attraction attraction = Attraction.builder().name("西湖").build();
        TripPlan plan = planWith(attraction);

        when(mapDispatcher.searchPoiUnified("西湖", "杭州", true)).thenReturn(List.of(POIInfo.builder()
                .id("B0FFH1ABCD")
                .name("杭州西湖风景名胜区")
                .address("西湖区龙井路1号")
                .location(Location.builder().longitude(120.1304).latitude(30.2592).build())
                .build()));
        when(mapDispatcher.getEffectiveMapProvider()).thenReturn("amap");
        when(attractionImageService.resolveImage("西湖", "杭州", "B0FFH1ABCD")).thenReturn(
                AttractionImageResult.verified("https://aos-cdn-image.amap.com/xihu.jpg", "amap",
                        "杭州西湖风景名胜区", "B0FFH1ABCD", 0.95));

        enricher.enrich(plan);

        assertThat(attraction.getPoiId()).isEqualTo("B0FFH1ABCD");
        assertThat(attraction.getLocation().getLatitude()).isEqualTo(30.2592);
        assertThat(attraction.getAddress()).isEqualTo("西湖区龙井路1号");
        assertThat(attraction.getImageUrl()).isEqualTo("https://aos-cdn-image.amap.com/xihu.jpg");
        assertThat(attraction.getVerificationStatus()).isEqualTo("verified");
        assertThat(attraction.getSource()).isEqualTo("map_api");
        assertThat(attraction.getProvider()).isEqualTo("amap");
        assertThat(attraction.getVerifiedAt()).isNotBlank();
    }

    @Test
    void enrich_withoutPoiMatch_keepsAiSuggested() {
        Attraction attraction = Attraction.builder().name("某个不存在的地方").build();
        TripPlan plan = planWith(attraction);

        when(mapDispatcher.searchPoiUnified("某个不存在的地方", "杭州", true)).thenReturn(List.of());
        when(attractionImageService.resolveImage(anyString(), anyString(), anyString()))
                .thenReturn(AttractionImageResult.notFound());

        enricher.enrich(plan);

        assertThat(attraction.getPoiId()).isBlank();
        assertThat(attraction.getVerificationStatus()).isEqualTo("ai_suggested");
        assertThat(attraction.getSource()).isEqualTo("ai");
        assertThat(attraction.getImageUrl()).isNull();
    }

    @Test
    void enrich_ignoresUnrelatedPoiNames() {
        Attraction attraction = Attraction.builder().name("西湖").build();
        TripPlan plan = planWith(attraction);

        when(mapDispatcher.searchPoiUnified("西湖", "杭州", true)).thenReturn(List.of(POIInfo.builder()
                .id("B0OTHER")
                .name("西湖区人民政府")
                .location(Location.builder().longitude(120.1).latitude(30.2).build())
                .build()));

        enricher.enrich(plan);

        assertThat(attraction.getPoiId()).isBlank();
        assertThat(attraction.getVerificationStatus()).isEqualTo("ai_suggested");
    }
}
