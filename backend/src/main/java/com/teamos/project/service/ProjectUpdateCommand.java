package com.teamos.project.service;

import jakarta.validation.constraints.AssertTrue;

public record ProjectUpdateCommand(
        boolean nameProvided,
        String name,
        boolean descriptionProvided,
        String description
) {

    public static final int MAX_DESCRIPTION_LENGTH = 10_000;

    @AssertTrue(message = "At least one project field must be provided")
    public boolean hasChanges() {
        return nameProvided || descriptionProvided;
    }

    @AssertTrue(message = "Project name must contain between 1 and 150 characters")
    public boolean hasValidName() {
        if (!nameProvided) {
            return true;
        }
        if (name == null) {
            return false;
        }
        String normalizedName = name.strip();
        return !normalizedName.isEmpty() && normalizedName.length() <= 150;
    }

    @AssertTrue(message = "Project description must not exceed 10000 characters")
    public boolean hasValidDescription() {
        return !descriptionProvided
                || description == null
                || description.length() <= MAX_DESCRIPTION_LENGTH;
    }
}
