package ru.lab.jadeproduction.model;

import java.util.Locale;

public final class ProductionTask {
    private final String id;
    private final String partType;
    private final String operation;
    private final double minutesPerUnit;
    private final String requiredSkill;

    public ProductionTask(String id, String partType, String operation,
                          double minutesPerUnit, String requiredSkill) {
        this.id = id;
        this.partType = partType;
        this.operation = operation;
        this.minutesPerUnit = minutesPerUnit;
        this.requiredSkill = requiredSkill;
    }

    public String getId() {
        return id;
    }

    public String getPartType() {
        return partType;
    }

    public String getOperation() {
        return operation;
    }

    public double getMinutesPerUnit() {
        return minutesPerUnit;
    }

    public String getRequiredSkill() {
        return requiredSkill;
    }

    public String toHumanString() {
        return String.format(Locale.US, "%s %s %.2f min", partType, operation, minutesPerUnit);
    }
}
