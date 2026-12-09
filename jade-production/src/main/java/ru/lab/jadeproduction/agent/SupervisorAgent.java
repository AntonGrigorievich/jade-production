package ru.lab.jadeproduction.agent;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAException;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import ru.lab.jadeproduction.io.PlanLoader;
import ru.lab.jadeproduction.io.PlanWriter;
import ru.lab.jadeproduction.model.ProductionProblem;
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.model.WorkerProfile;
import ru.lab.jadeproduction.protocol.Protocol;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Технический агент жизненного цикла. Он не назначает задания рабочим.
 * Операционные агенты выполняют начальное распределение, а рабочие
 * напрямую договариваются о переносах в фазе оптимизации.
 */
public final class SupervisorAgent extends Agent {
    private static final int DISCOVERY_TIMEOUT_TICKS = 30;
    private static final int ROUND_TIMEOUT_TICKS = 10;

    private ProductionProblem problem;
    private String outputFile;
    private Set<String> expectedOperationIds;
    private final Map<String, AID> workers = new LinkedHashMap<String, AID>();
    private final Map<String, AID> operations = new LinkedHashMap<String, AID>();
    private final Set<String> completedOperations = new LinkedHashSet<String>();
    private final Set<String> startedWorkers = new LinkedHashSet<String>();
    private final Map<String, Set<String>> reports = new LinkedHashMap<String, Set<String>>();
    private final Map<String, Double> loads = new LinkedHashMap<String, Double>();
    private final Set<String> blockedInitiators = new LinkedHashSet<String>();
    private int phase;
    private int ticks;
    private int round;
    private int roundStartedAt;
    private boolean roundDone;
    private boolean roundChanged;
    private boolean operationsBegun;
    private int reportsExpected;

    @Override
    protected void setup() {
        Object[] arguments = getArguments();
        String dataDirectory = arguments.length == 0 ? "data" : String.valueOf(arguments[0]);
        outputFile = arguments.length < 2 ? "output/final-plan.csv" : String.valueOf(arguments[1]);
        String operationIds = arguments.length < 3 ? "" : String.valueOf(arguments[2]);
        expectedOperationIds = new LinkedHashSet<String>(Protocol.parseIds(operationIds));
        try {
            problem = PlanLoader.load(dataDirectory);
        } catch (IOException exception) {
            System.err.println("Не удалось загрузить производственный план: " + exception.getMessage());
            doDelete();
            return;
        }
        for (WorkerProfile worker : problem.getWorkers()) {
            loads.put(worker.getId(), 0.0);
        }
        phase = 0;
        addBehaviour(new MessageLoop());
        addBehaviour(new Watchdog(this, 1000));
        System.out.println("[supervisor] операций: " + expectedOperationIds.size()
                + ", заданий: " + problem.getTasks().size());
    }

    private void discoverAgents() {
        discover("production-worker", workers, problem.getWorkersById().keySet());
        discover("production-operation", operations, expectedOperationIds);
        boolean workersReady = workers.keySet().containsAll(problem.getWorkersById().keySet());
        boolean operationsReady = operations.keySet().containsAll(expectedOperationIds);
        boolean timeout = ticks >= DISCOVERY_TIMEOUT_TICKS && !workers.isEmpty() && !operations.isEmpty();
        if ((workersReady && operationsReady) || timeout) {
            startSystem();
        }
    }

    private void discover(String type, Map<String, AID> destination, Set<String> expectedIds) {
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription service = new ServiceDescription();
        service.setType(type);
        template.addServices(service);
        try {
            for (DFAgentDescription description : DFService.search(this, template)) {
                String id = description.getName().getLocalName();
                if (expectedIds.contains(id)) {
                    destination.put(id, description.getName());
                }
            }
        } catch (FIPAException exception) {
            System.err.println("Ошибка поиска агентов " + type + ": " + exception.getMessage());
        }
    }

    private void startSystem() {
        phase = 1;
        List<String> activeWorkerIds = new ArrayList<String>(workers.keySet());
        Collections.sort(activeWorkerIds);
        String config = "CONFIG|" + Protocol.workers(problem.getWorkers()) + "|" + Protocol.tasks(problem.getTasks());
        for (String workerId : activeWorkerIds) {
            send(workers.get(workerId), ACLMessage.REQUEST, config);
        }
        String activeData = Protocol.ids(activeWorkerIds);
        startedWorkers.clear();
        operationsBegun = false;
        for (String workerId : activeWorkerIds) {
            send(workers.get(workerId), ACLMessage.REQUEST,
                    "START_WORKERS|" + activeData + "|" + operations.size());
        }
        roundStartedAt = ticks;
        System.out.println("[supervisor] активные рабочие: " + activeWorkerIds);
    }

    private void handleWorkerStarted(String content) {
        String id = Protocol.decode(content.split("\\|", -1)[1]);
        startedWorkers.add(id);
        if (!operationsBegun && startedWorkers.containsAll(workers.keySet())) {
            beginOperations();
        }
    }

    private void beginOperations() {
        operationsBegun = true;
        String activeData = Protocol.ids(workers.keySet());
        for (AID operation : operations.values()) {
            send(operation, ACLMessage.REQUEST, "BEGIN|" + activeData);
        }
    }

    private void handleOperationDone(String content) {
        String[] fields = content.split("\\|", -1);
        String operationId = Protocol.decode(fields[1]);
        completedOperations.add(operationId);
        int remaining = Integer.parseInt(fields[2]);
        if (remaining > 0) {
            System.err.println("[supervisor] операция " + operationId
                    + " имеет неназначенный остаток " + remaining);
        }
        if (completedOperations.containsAll(operations.keySet())) {
            startOptimization();
        }
    }

    private void startOptimization() {
        if (phase >= 2) {
            return;
        }
        phase = 2;
        blockedInitiators.clear();
        round = 0;
        for (AID worker : workers.values()) {
            send(worker, ACLMessage.REQUEST, "OPTIMIZE_START");
        }
        startNextRound();
    }

    private void startNextRound() {
        if (phase != 2 || workers.isEmpty()) {
            return;
        }
        if (round >= Math.max(10, problem.getTasks().size() * 2 + workers.size())
                || blockedInitiators.size() >= workers.size()) {
            requestReports();
            return;
        }
        round++;
        roundStartedAt = ticks;
        roundDone = false;
        roundChanged = false;
        String excluded = Protocol.ids(blockedInitiators);
        for (AID worker : workers.values()) {
            send(worker, ACLMessage.REQUEST,
                    "OPTIMIZE_ROUND|" + round + "|" + excluded);
        }
        System.out.println("[supervisor] раунд оптимизации " + round);
    }

    private void handleLoadState(String content) {
        String[] fields = content.split("\\|", -1);
        int stateRound = Integer.parseInt(fields[1]);
        if (stateRound == round) {
            String workerId = Protocol.decode(fields[2]);
            loads.put(workerId, Double.parseDouble(fields[3]));
        }
    }

    private void handleRoundDone(String content) {
        String[] fields = content.split("\\|", -1);
        int doneRound = Integer.parseInt(fields[2]);
        if (phase != 2 || doneRound != round || roundDone) {
            return;
        }
        String workerId = Protocol.decode(fields[1]);
        loads.put(workerId, Double.parseDouble(fields[3]));
        roundChanged = Boolean.parseBoolean(fields[4]);
        roundDone = true;
        if (roundChanged) {
            blockedInitiators.clear();
        } else {
            blockedInitiators.add(workerId);
        }
        startNextRound();
    }

    private void requestReports() {
        if (phase == 3) {
            return;
        }
        phase = 3;
        reports.clear();
        reportsExpected = workers.size();
        for (AID worker : workers.values()) {
            send(worker, ACLMessage.REQUEST, "REPORT_REQUEST");
        }
        System.out.println("[supervisor] оптимизация завершена, запрошены отчёты");
    }

    private void handleReport(String content) {
        String[] fields = content.split("\\|", -1);
        String workerId = Protocol.decode(fields[1]);
        loads.put(workerId, Double.parseDouble(fields[2]));
        reports.put(workerId, Protocol.parseIds(fields.length > 3 ? fields[3] : ""));
        if (reports.size() >= reportsExpected) {
            writeResult();
        }
    }

    private void writeResult() {
        Map<String, List<ProductionTask>> assignments = new LinkedHashMap<String, List<ProductionTask>>();
        for (String workerId : workers.keySet()) {
            assignments.put(workerId, new ArrayList<ProductionTask>());
        }
        Set<String> assignedIds = new LinkedHashSet<String>();
        for (Map.Entry<String, Set<String>> report : reports.entrySet()) {
            List<ProductionTask> workerTasks = assignments.get(report.getKey());
            if (workerTasks == null) {
                continue;
            }
            for (String taskId : report.getValue()) {
                ProductionTask task = problem.getTasksById().get(taskId);
                if (task != null && assignedIds.add(taskId)) {
                    workerTasks.add(task);
                }
            }
        }
        try {
            PlanWriter.write(outputFile, problem, assignments);
            System.out.println("[supervisor] результат записан в " + outputFile);
        } catch (IOException exception) {
            System.err.println("Не удалось записать результат: " + exception.getMessage());
        }
        for (AID worker : workers.values()) {
            send(worker, ACLMessage.REQUEST, "STOP");
        }
        doDelete();
    }

    private void checkTimeout() {
        if (phase == 0) {
            discoverAgents();
        } else if (phase == 1 && !operationsBegun && ticks - roundStartedAt > DISCOVERY_TIMEOUT_TICKS) {
            beginOperations();
        } else if (phase == 1 && operationsBegun && ticks - roundStartedAt > DISCOVERY_TIMEOUT_TICKS) {
            System.err.println("Истёк срок ожидания завершения операционных агентов");
            startOptimization();
        } else if (phase == 2 && ticks - roundStartedAt > ROUND_TIMEOUT_TICKS) {
            System.err.println("Раунд оптимизации завершён по тайм-ауту");
            roundDone = true;
            startNextRound();
        }
    }

    private void send(AID recipient, int performative, String content) {
        ACLMessage message = new ACLMessage(performative);
        message.addReceiver(recipient);
        message.setContent(content);
        send(message);
    }

    private final class MessageLoop extends CyclicBehaviour {
        @Override
        public void action() {
            ACLMessage message = receive();
            if (message == null) {
                block();
                return;
            }
            String content = message.getContent();
            if (content.startsWith("WORKER_STARTED|")) {
                handleWorkerStarted(content);
            } else if (content.startsWith("OP_DONE|")) {
                handleOperationDone(content);
            } else if (content.startsWith("LOAD_STATE|")) {
                handleLoadState(content);
            } else if (content.startsWith("ROUND_DONE|")) {
                handleRoundDone(content);
            } else if (content.startsWith("REPORT|")) {
                handleReport(content);
            }
        }
    }

    private final class Watchdog extends TickerBehaviour {
        private Watchdog(Agent agent, long period) {
            super(agent, period);
        }

        @Override
        protected void onTick() {
            ticks++;
            checkTimeout();
        }
    }
}
