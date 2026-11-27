package com.teamos.activity.dto;

import java.util.List;

public record ActivityPageResponse(
        List<ActivityResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {

    public ActivityPageResponse {
        items = List.copyOf(items);
    }
}
