package ru.lab.jadeproduction.model;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class WorkerProfile {
    private final String id;
    private final String name;
    private final Set<String> skills;

    public WorkerProfile(String id, String name, Set<String> skills) {
        this.id = id;
        this.name = name;
        this.skills = Collections.unmodifiableSet(new LinkedHashSet<String>(skills));
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Set<String> getSkills() {
        return skills;
    }

    public boolean canPerform(String requiredSkill) {
        return skills.contains(requiredSkill);
    }
}
