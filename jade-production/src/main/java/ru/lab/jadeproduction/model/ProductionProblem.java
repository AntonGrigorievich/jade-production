package ru.lab.jadeproduction.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ProductionProblem {
    private final List<WorkerProfile> workers;
    private final List<ProductionTask> tasks;
    private final Map<String, WorkerProfile> workersById;
    private final Map<String, ProductionTask> tasksById;

    public ProductionProblem(List<WorkerProfile> workers, List<ProductionTask> tasks) {
        this.workers = Collections.unmodifiableList(new ArrayList<WorkerProfile>(workers));
        this.tasks = Collections.unmodifiableList(new ArrayList<ProductionTask>(tasks));
        this.workersById = new LinkedHashMap<String, WorkerProfile>();
        this.tasksById = new LinkedHashMap<String, ProductionTask>();
        for (WorkerProfile worker : workers) {
            workersById.put(worker.getId(), worker);
        }
        for (ProductionTask task : tasks) {
            tasksById.put(task.getId(), task);
        }
    }

    public List<WorkerProfile> getWorkers() {
        return workers;
    }

    public List<ProductionTask> getTasks() {
        return tasks;
    }

    public Map<String, WorkerProfile> getWorkersById() {
        return Collections.unmodifiableMap(workersById);
    }

    public Map<String, ProductionTask> getTasksById() {
        return Collections.unmodifiableMap(tasksById);
    }
}
