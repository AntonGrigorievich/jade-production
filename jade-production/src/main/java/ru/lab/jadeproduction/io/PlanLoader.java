package ru.lab.jadeproduction.io;

import ru.lab.jadeproduction.model.ProductionProblem;
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.model.WorkerProfile;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class PlanLoader {
    private PlanLoader() {
    }

    public static ProductionProblem load(String directory) throws IOException {
        Path base = Paths.get(directory);
        List<WorkerProfile> workers = readWorkers(base.resolve("workers.csv"));
        List<ProductionTask> tasks = readTasks(base.resolve("tasks.csv"));
        validate(workers, tasks);
        return new ProductionProblem(workers, tasks);
    }

    private static List<WorkerProfile> readWorkers(Path file) throws IOException {
        List<WorkerProfile> result = new ArrayList<WorkerProfile>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty() || line.trim().startsWith("#")
                        || line.trim().startsWith("workerId,")) {
                    continue;
                }
                String[] columns = line.split(",", -1);
                if (columns.length != 3) {
                    throw new IOException("Некорректная строка workers.csv: " + lineNumber);
                }
                Set<String> skills = new LinkedHashSet<String>();
                for (String skill : columns[2].split("\\|")) {
                    if (!skill.trim().isEmpty()) {
                        skills.add(skill.trim());
                    }
                }
                result.add(new WorkerProfile(columns[0].trim(), columns[1].trim(), skills));
            }
        }
        return result;
    }

    private static List<ProductionTask> readTasks(Path file) throws IOException {
        List<ProductionTask> result = new ArrayList<ProductionTask>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty() || line.trim().startsWith("#")
                        || line.trim().startsWith("taskId,")) {
                    continue;
                }
                String[] columns = line.split(",", -1);
                if (columns.length != 6) {
                    throw new IOException("Некорректная строка tasks.csv: " + lineNumber);
                }
                int quantity;
                double minutes;
                try {
                    quantity = Integer.parseInt(columns[3].trim());
                    minutes = Double.parseDouble(columns[4].trim());
                } catch (NumberFormatException exception) {
                    throw new IOException("Количество и трудоёмкость должны быть числами в строке " + lineNumber, exception);
                }
                if (quantity <= 0 || minutes <= 0) {
                    throw new IOException("Количество и трудоёмкость должны быть положительными в строке " + lineNumber);
                }
                for (int unit = 1; unit <= quantity; unit++) {
                    String id = columns[0].trim() + "-" + unit;
                    result.add(new ProductionTask(id, columns[1].trim(), columns[2].trim(),
                            minutes, columns[5].trim()));
                }
            }
        }
        return result;
    }

    private static void validate(List<WorkerProfile> workers, List<ProductionTask> tasks) throws IOException {
        if (workers.isEmpty()) {
            throw new IOException("Файл workers.csv не содержит работников");
        }
        Set<String> workerIds = new HashSet<String>();
        for (WorkerProfile worker : workers) {
            if (worker.getId().isEmpty() || !workerIds.add(worker.getId())) {
                throw new IOException("Идентификаторы работников должны быть непустыми и уникальными");
            }
            if (worker.getSkills().isEmpty()) {
                throw new IOException("У работника " + worker.getId() + " нет навыков");
            }
        }
        Set<String> taskIds = new HashSet<String>();
        for (ProductionTask task : tasks) {
            if (!taskIds.add(task.getId())) {
                throw new IOException("Идентификаторы заданий должны быть уникальными: " + task.getId());
            }
        }
    }
}
