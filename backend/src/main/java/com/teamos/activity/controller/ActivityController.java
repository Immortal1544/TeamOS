package com.teamos.activity.controller;

import com.teamos.activity.dto.ActivityPageResponse;
import com.teamos.activity.service.ActivityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/activities")
public class ActivityController {

    private final ActivityService activityService;

    public ActivityController(ActivityService activityService) {
        this.activityService = activityService;
    }

    @GetMapping
    public ActivityPageResponse findOrganizationActivity(
            @PathVariable UUID organizationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + ActivityService.DEFAULT_PAGE_SIZE) int size
    ) {
        return activityService.findOrganizationActivity(organizationId, page, size);
    }
}
