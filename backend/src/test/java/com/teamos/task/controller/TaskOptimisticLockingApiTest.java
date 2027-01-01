package com.teamos.task.controller;

import com.teamos.common.exception.ApiExceptionHandler;
import com.teamos.task.entity.Task;
import com.teamos.task.service.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskOptimisticLockingApiTest {

    private final TaskService taskService = mock(TaskService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = standaloneSetup(new TaskController(taskService))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void optimisticLockingFailureReturnsConflict() throws Exception {
        UUID organizationId = UUID.randomUUID();
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID assigneeId = UUID.randomUUID();

        when(taskService.update(
                eq(organizationId),
                eq(workspaceId),
                eq(projectId),
                eq(taskId),
                any()
        )).thenThrow(new ObjectOptimisticLockingFailureException(Task.class, taskId));

        mockMvc.perform(patch(
                        "/api/v1/organizations/{organizationId}/workspaces/{workspaceId}"
                                + "/projects/{projectId}/tasks/{taskId}",
                        organizationId,
                        workspaceId,
                        projectId,
                        taskId
                )
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"assigneeId\":\"" + assigneeId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail")
                        .value("Resource was modified by another request"));
    }
}
