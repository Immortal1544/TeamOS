package com.teamos.project.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.AssertTrue;

public final class UpdateProjectRequest {

    private boolean nameProvided;
    private String name;
    private boolean descriptionProvided;
    private String description;

    @JsonSetter("name")
    public void setName(String name) {
        this.nameProvided = true;
        this.name = name == null ? null : name.strip();
    }

    @JsonSetter("description")
    public void setDescription(String description) {
        this.descriptionProvided = true;
        this.description = description;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    @JsonIgnore
    public boolean isNameProvided() {
        return nameProvided;
    }

    @JsonIgnore
    public boolean isDescriptionProvided() {
        return descriptionProvided;
    }

    @JsonIgnore
    @AssertTrue(message = "At least one project field must be provided")
    public boolean isUpdateValid() {
        return (nameProvided || descriptionProvided)
                && (!nameProvided
                || name != null && !name.isBlank() && name.length() <= 150)
                && (!descriptionProvided
                || description == null || description.length() <= 10_000);
    }
}
