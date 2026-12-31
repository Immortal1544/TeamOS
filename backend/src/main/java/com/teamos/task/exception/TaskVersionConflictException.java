package com.teamos.task.exception;

public class TaskVersionConflictException extends RuntimeException {

    public TaskVersionConflictException(long expectedVersion, long currentVersion) {
        super(String.format(
                "Task version conflict: expected version %d but current version is %d",
                expectedVersion,
                currentVersion
        ));
    }
}
