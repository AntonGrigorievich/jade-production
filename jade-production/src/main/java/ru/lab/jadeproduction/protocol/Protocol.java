package ru.lab.jadeproduction.protocol;

import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.model.WorkerProfile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Protocol {
    private Protocol() {
    }

    public static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String decode(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }

    public static String workers(Collection<WorkerProfile> profiles) {
        List<String> records = new ArrayList<String>();
        for (WorkerProfile profile : profiles) {
            records.add(encode(profile.getId()) + "," + encode(profile.getName()) + "," + encode(join(profile.getSkills(), "|")));
        }
        return join(records, ";");
    }

    public static List<WorkerProfile> parseWorkers(String value) {
        List<WorkerProfile> result = new ArrayList<WorkerProfile>();
        if (value.isEmpty()) {
            return result;
        }
        for (String record : value.split(";", -1)) {
            String[] fields = record.split(",", -1);
            Set<String> skills = new LinkedHashSet<String>();
            for (String skill : decode(fields[2]).split("\\|")) {
                if (!skill.isEmpty()) {
                    skills.add(skill);
                }
            }
            result.add(new WorkerProfile(decode(fields[0]), decode(fields[1]), skills));
        }
        return result;
    }

    public static String tasks(Collection<ProductionTask> tasks) {
        List<String> records = new ArrayList<String>();
        for (ProductionTask task : tasks) {
            records.add(encode(task.getId()) + "," + encode(task.getPartType()) + ","
                    + encode(task.getOperation()) + "," + encode(Double.toString(task.getMinutesPerUnit()))
                    + "," + encode(task.getRequiredSkill()));
        }
        return join(records, ";");
    }

    public static List<ProductionTask> parseTasks(String value) {
        List<ProductionTask> result = new ArrayList<ProductionTask>();
        if (value.isEmpty()) {
            return result;
        }
        for (String record : value.split(";", -1)) {
            String[] fields = record.split(",", -1);
            result.add(new ProductionTask(decode(fields[0]), decode(fields[1]), decode(fields[2]),
                    Double.parseDouble(decode(fields[3])), decode(fields[4])));
        }
        return result;
    }

    public static String ids(Collection<String> ids) {
        List<String> encoded = new ArrayList<String>();
        for (String id : ids) {
            encoded.add(encode(id));
        }
        return join(encoded, ";");
    }

    public static Set<String> parseIds(String value) {
        Set<String> result = new LinkedHashSet<String>();
        if (!value.isEmpty()) {
            for (String id : value.split(";", -1)) {
                result.add(decode(id));
            }
        }
        return result;
    }

    public static String loads(Map<String, Double> loads) {
        List<String> encoded = new ArrayList<String>();
        for (Map.Entry<String, Double> entry : loads.entrySet()) {
            encoded.add(encode(entry.getKey()) + "=" + entry.getValue());
        }
        return join(encoded, ";");
    }

    public static Map<String, Double> parseLoads(String value) {
        Map<String, Double> result = new LinkedHashMap<String, Double>();
        if (!value.isEmpty()) {
            for (String record : value.split(";", -1)) {
                int separator = record.lastIndexOf('=');
                if (separator < 0) {
                    throw new IllegalArgumentException("Некорректная карта загрузки: " + record);
                }
                result.put(decode(record.substring(0, separator)),
                        Double.parseDouble(record.substring(separator + 1)));
            }
        }
        return result;
    }

    private static String join(Collection<String> values, String delimiter) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) {
                result.append(delimiter);
            }
            result.append(value);
        }
        return result.toString();
    }
}
