package ru.lab.jadeproduction;

import jade.core.Profile;
import jade.core.ProfileImpl;
import jade.core.Runtime;
import jade.wrapper.AgentController;
import jade.wrapper.ContainerController;
import ru.lab.jadeproduction.agent.OperationAgent;
import ru.lab.jadeproduction.agent.SupervisorAgent;
import ru.lab.jadeproduction.agent.WorkerAgent;
import ru.lab.jadeproduction.io.PlanLoader;
import ru.lab.jadeproduction.model.ProductionProblem;
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.protocol.Protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ServerLauncher {
    private ServerLauncher() {
    }

    public static void main(String[] args) throws Exception {
        String dataDirectory = args.length == 0 ? "data" : args[0];
        String outputFile = args.length < 2 ? "output/final-plan.csv" : args[1];
        ProductionProblem problem = PlanLoader.load(dataDirectory);
        Map<String, List<ProductionTask>> operationGroups = new LinkedHashMap<String, List<ProductionTask>>();
        for (ProductionTask task : problem.getTasks()) {
            String key = task.getOperation() + "\u0000" + task.getRequiredSkill()
                    + "\u0000" + task.getMinutesPerUnit();
            operationGroups.computeIfAbsent(key, ignored -> new ArrayList<ProductionTask>()).add(task);
        }
        List<String> operationIds = new ArrayList<String>();
        for (int index = 0; index < operationGroups.size(); index++) {
            operationIds.add("op" + (index + 1));
        }
        Runtime runtime = Runtime.instance();
        ProfileImpl profile = new ProfileImpl();
        profile.setParameter(Profile.GUI, "true");
        ContainerController main = runtime.createMainContainer(profile);

        AgentController supervisor = main.createNewAgent("supervisor", SupervisorAgent.class.getName(),
                new Object[]{dataDirectory, outputFile, Protocol.ids(operationIds)});
        supervisor.start();

        int operationIndex = 0;
        for (List<ProductionTask> operationTasks : operationGroups.values()) {
            String operationId = operationIds.get(operationIndex++);
            AgentController operation = main.createNewAgent(operationId, OperationAgent.class.getName(),
                    new Object[]{operationId, Protocol.tasks(operationTasks), "supervisor"});
            operation.start();
        }

        for (int index = 2; index < args.length; index++) {
            String workerId = args[index];
            AgentController worker = main.createNewAgent(workerId, WorkerAgent.class.getName(),
                    new Object[]{workerId});
            worker.start();
        }
        System.out.println("Сервер JADE запущен. Операционных агентов: " + operationIds.size()
                + ". Рабочих в этом контейнере: " + Math.max(0, args.length - 2));
    }
}
