package ru.lab.jadeproduction.io;

import ru.lab.jadeproduction.model.ProductionProblem;
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.model.WorkerProfile;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PlanWriter {
    private PlanWriter() {
    }

    public static void write(String fileName, ProductionProblem problem,
                             Map<String, List<ProductionTask>> assignments) throws IOException {
        Path output = Paths.get(fileName);
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Map<String, Double> loads = new LinkedHashMap<String, Double>();
        for (WorkerProfile worker : problem.getWorkers()) {
            double load = 0;
            for (ProductionTask task : assignments.getOrDefault(worker.getId(), Collections.<ProductionTask>emptyList())) {
                load += task.getMinutesPerUnit();
            }
            loads.put(worker.getId(), load);
        }

        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            writer.write("# Итоговое распределение производственных заданий");
            writer.newLine();
            writer.write("# Время указано в минутах. Каждая строка входного количества разбита на единичные задания.");
            writer.newLine();
            writer.write("workerId,workerName,totalMinutes,partType,operation,quantity,minutesPerUnit");
            writer.newLine();
            for (WorkerProfile worker : problem.getWorkers()) {
                List<ProductionTask> tasks = new ArrayList<ProductionTask>(
                        assignments.getOrDefault(worker.getId(), Collections.<ProductionTask>emptyList()));
                Collections.sort(tasks, Comparator.comparing(ProductionTask::getId));
                Map<String, Integer> quantities = new LinkedHashMap<String, Integer>();
                Map<String, ProductionTask> representative = new LinkedHashMap<String, ProductionTask>();
                for (ProductionTask task : tasks) {
                    String key = task.getPartType() + "\t" + task.getOperation();
                    quantities.put(key, quantities.getOrDefault(key, 0) + 1);
                    representative.put(key, task);
                }
                if (quantities.isEmpty()) {
                    writer.write(String.format(Locale.US, "%s,%s,%.2f,,,,", worker.getId(), worker.getName(), loads.get(worker.getId())));
                    writer.newLine();
                } else {
                    for (Map.Entry<String, Integer> entry : quantities.entrySet()) {
                        ProductionTask task = representative.get(entry.getKey());
                        writer.write(String.format(Locale.US, "%s,%s,%.2f,%s,%s,%d,%.2f",
                                worker.getId(), worker.getName(), loads.get(worker.getId()), task.getPartType(),
                                task.getOperation(), entry.getValue(), task.getMinutesPerUnit()));
                        writer.newLine();
                    }
                }
            }
            writer.newLine();
            writer.write("# Неназначенные задания");
            writer.newLine();
            for (ProductionTask task : problem.getTasks()) {
                boolean assigned = false;
                for (List<ProductionTask> workerTasks : assignments.values()) {
                    for (ProductionTask assignedTask : workerTasks) {
                        if (assignedTask.getId().equals(task.getId())) {
                            assigned = true;
                            break;
                        }
                    }
                    if (assigned) {
                        break;
                    }
                }
                if (!assigned) {
                    writer.write(task.getId() + "," + task.getPartType() + "," + task.getOperation());
                    writer.newLine();
                }
            }
        }
    }
}
