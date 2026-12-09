package ru.lab.jadeproduction.agent;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAException;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.model.WorkerProfile;
import ru.lab.jadeproduction.protocol.Protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Агент исполнителя. После начального плана он сам участвует в переговорах с коллегами. */
public final class WorkerAgent extends Agent {
    private static final double EPSILON = 0.000001;

    private String workerId;
    private WorkerProfile profile;
    private AID supervisor;
    private final Map<String, WorkerProfile> profiles = new LinkedHashMap<String, WorkerProfile>();
    private final Map<String, ProductionTask> tasks = new LinkedHashMap<String, ProductionTask>();
    private final Map<String, ProductionTask> assigned = new LinkedHashMap<String, ProductionTask>();
    private final Set<String> activeWorkerIds = new LinkedHashSet<String>();
    private final Map<String, Double> roundLoads = new LinkedHashMap<String, Double>();
    private Set<String> excludedInitiators = new LinkedHashSet<String>();
    private int currentRound = -1;
    private String pendingOutgoingTaskId;
    private int pendingOutgoingRound = -1;
    private String pendingIncomingTaskId;
    private int pendingIncomingRound = -1;
    private AID pendingIncomingSender;
    private boolean initialised;

    @Override
    protected void setup() {
        Object[] arguments = getArguments();
        workerId = arguments.length == 0 ? getLocalName() : String.valueOf(arguments[0]);
        registerInDirectory();
        addBehaviour(new MessageLoop());
        System.out.println("[" + workerId + "] агент рабочего запущен в контейнере " + getContainerController());
    }

    private void registerInDirectory() {
        DFAgentDescription description = new DFAgentDescription();
        description.setName(getAID());
        ServiceDescription service = new ServiceDescription();
        service.setType("production-worker");
        service.setName(workerId);
        description.addServices(service);
        try {
            DFService.register(this, description);
        } catch (FIPAException exception) {
            throw new IllegalStateException("Не удалось зарегистрировать рабочего в DF", exception);
        }
    }

    private void handleConfig(ACLMessage message) {
        supervisor = message.getSender();
        String[] fields = message.getContent().split("\\|", -1);
        profiles.clear();
        for (WorkerProfile worker : Protocol.parseWorkers(fields[1])) {
            profiles.put(worker.getId(), worker);
        }
        profile = profiles.get(workerId);
        if (profile == null) {
            throw new IllegalStateException("Работник " + workerId + " отсутствует во входном файле");
        }
        tasks.clear();
        for (ProductionTask task : Protocol.parseTasks(fields[2])) {
            tasks.put(task.getId(), task);
        }
        send(supervisor, ACLMessage.INFORM, "WORKER_READY|" + Protocol.encode(workerId));
    }

    private void handleStartWorkers(String content) {
        String[] fields = content.split("\\|", -1);
        activeWorkerIds.clear();
        activeWorkerIds.addAll(Protocol.parseIds(fields[1]));
        initialised = true;
        send(supervisor, ACLMessage.INFORM, "WORKER_STARTED|" + Protocol.encode(workerId));
    }

    private void handleOperationCall(ACLMessage message) {
        String[] fields = message.getContent().split("\\|", -1);
        String operationId = Protocol.decode(fields[1]);
        String requiredSkill = Protocol.decode(fields[2]);
        double minutesPerUnit = Double.parseDouble(fields[3]);
        int requestedQuantity = Integer.parseInt(fields[4]);
        System.out.printf("[%s] <- %s: CFP операции %s, потребность=%d%n",
                workerId, message.getSender().getLocalName(), operationId, requestedQuantity);
        if (!initialised || !profile.canPerform(requiredSkill) || requestedQuantity <= 0) {
            send(message.getSender(), ACLMessage.REFUSE,
                    "REFUSE|" + Protocol.encode(operationId) + "|" + Protocol.encode(workerId)
                            + "|incompatible_skill");
            System.out.printf("[%s] -> %s: REFUSE операции %s%n",
                    workerId, message.getSender().getLocalName(), operationId);
            return;
        }
        int eligibleWorkers = 0;
        for (String id : activeWorkerIds) {
            WorkerProfile worker = profiles.get(id);
            if (worker != null && worker.canPerform(requiredSkill)) {
                eligibleWorkers++;
            }
        }
        if (eligibleWorkers == 0) {
            send(message.getSender(), ACLMessage.REFUSE,
                    "REFUSE|" + Protocol.encode(operationId) + "|" + Protocol.encode(workerId)
                            + "|no_eligible_workers");
            return;
        }
        int proposedQuantity = (int) Math.ceil((double) requestedQuantity / eligibleWorkers);
        double currentLoad = load();
        send(message.getSender(), ACLMessage.PROPOSE,
                "PROPOSE|" + Protocol.encode(operationId) + "|" + Protocol.encode(workerId)
                        + "|" + proposedQuantity + "|" + currentLoad);
        System.out.printf("[%s] -> %s: PROPOSE операции %s, количество=%d%n",
                workerId, message.getSender().getLocalName(), operationId, proposedQuantity);
    }

    private void handleOptimizeRound(String content) {
        if (!initialised) {
            return;
        }
        String[] fields = content.split("\\|", -1);
        currentRound = Integer.parseInt(fields[1]);
        excludedInitiators = new LinkedHashSet<String>(Protocol.parseIds(fields.length > 2 ? fields[2] : ""));
        pendingOutgoingTaskId = null;
        pendingOutgoingRound = -1;
        pendingIncomingTaskId = null;
        pendingIncomingRound = -1;
        pendingIncomingSender = null;
        roundLoads.clear();
        roundLoads.put(workerId, load());
        System.out.printf("[%s] оптимизация, раунд=%d, загрузка=%.2f%n", workerId, currentRound, load());
        send(supervisor, ACLMessage.INFORM, "LOAD_STATE|" + currentRound + "|"
                + Protocol.encode(workerId) + "|" + load());
        for (String id : activeWorkerIds) {
            if (!id.equals(workerId)) {
                send(new AID(id, AID.ISLOCALNAME), ACLMessage.INFORM,
                        "LOAD|" + currentRound + "|" + Protocol.encode(workerId) + "|" + load());
            }
        }
        maybeBecomeInitiator();
    }

    private void handleLoad(String content) {
        String[] fields = content.split("\\|", -1);
        int messageRound = Integer.parseInt(fields[1]);
        if (messageRound != currentRound) {
            return;
        }
        roundLoads.put(Protocol.decode(fields[2]), Double.parseDouble(fields[3]));
        maybeBecomeInitiator();
    }

    private void maybeBecomeInitiator() {
        if (currentRound < 0 || pendingOutgoingTaskId != null || roundLoads.size() < activeWorkerIds.size()) {
            return;
        }
        String initiator = highestLoadedAvailableWorker();
        if (!workerId.equals(initiator)) {
            return;
        }
        List<ProductionTask> candidates = new ArrayList<ProductionTask>(assigned.values());
        Collections.sort(candidates, Comparator.comparing(ProductionTask::getMinutesPerUnit).reversed());
        for (ProductionTask task : candidates) {
            String target = improvingTarget(task);
            if (target != null) {
                pendingOutgoingTaskId = task.getId();
                pendingOutgoingRound = currentRound;
                send(new AID(target, AID.ISLOCALNAME), ACLMessage.CFP,
                        "TRANSFER_CFP|" + currentRound + "|" + Protocol.encode(task.getId())
                                + "|" + load() + "|" + roundLoads.get(target));
                return;
            }
        }
        sendRoundDone(false);
    }

    private String highestLoadedAvailableWorker() {
        String result = null;
        for (String id : activeWorkerIds) {
            if (excludedInitiators.contains(id)) {
                continue;
            }
            if (result == null || roundLoads.getOrDefault(id, 0.0) > roundLoads.getOrDefault(result, 0.0)) {
                result = id;
            }
        }
        return result;
    }

    private String improvingTarget(ProductionTask task) {
        List<String> candidates = new ArrayList<String>();
        for (String id : activeWorkerIds) {
            WorkerProfile worker = profiles.get(id);
            if (!id.equals(workerId) && worker != null && worker.canPerform(task.getRequiredSkill())) {
                candidates.add(id);
            }
        }
        Collections.sort(candidates, (left, right) -> Double.compare(roundLoads.getOrDefault(left, Double.MAX_VALUE),
                roundLoads.getOrDefault(right, Double.MAX_VALUE)));
        for (String target : candidates) {
            double senderLoad = load();
            double targetLoad = roundLoads.getOrDefault(target, Double.MAX_VALUE);
            double before = Math.abs(senderLoad - targetLoad);
            double after = Math.abs(senderLoad - task.getMinutesPerUnit()
                    - targetLoad - task.getMinutesPerUnit());
            if (after + EPSILON < before) {
                return target;
            }
        }
        return null;
    }

    private void handleTransferCall(ACLMessage message) {
        String[] fields = message.getContent().split("\\|", -1);
        int messageRound = Integer.parseInt(fields[1]);
        if (messageRound > currentRound) {
            currentRound = messageRound;
        }
        String taskId = Protocol.decode(fields[2]);
        double senderLoad = Double.parseDouble(fields[3]);
        double targetLoad = load();
        ProductionTask task = tasks.get(taskId);
        System.out.printf("[%s] <- %s: TRANSFER_CFP, задание=%s%n",
                workerId, message.getSender().getLocalName(), taskId);
        boolean acceptable = messageRound == currentRound && pendingIncomingTaskId == null && task != null
                && profile.canPerform(task.getRequiredSkill()) && !assigned.containsKey(taskId)
                && senderLoad > targetLoad + EPSILON
                && Math.abs(senderLoad - task.getMinutesPerUnit()
                - targetLoad - task.getMinutesPerUnit()) + EPSILON < Math.abs(senderLoad - targetLoad);
        if (acceptable) {
            pendingIncomingTaskId = taskId;
            pendingIncomingRound = messageRound;
            pendingIncomingSender = message.getSender();
            send(message.getSender(), ACLMessage.PROPOSE,
                    "TRANSFER_PROPOSE|" + messageRound + "|" + Protocol.encode(taskId)
                            + "|" + Protocol.encode(workerId) + "|" + targetLoad);
            System.out.printf("[%s] -> %s: TRANSFER_PROPOSE, задание=%s%n",
                    workerId, message.getSender().getLocalName(), taskId);
        } else {
            send(message.getSender(), ACLMessage.REFUSE,
                    "TRANSFER_REFUSE|" + messageRound + "|" + Protocol.encode(taskId));
            System.out.printf("[%s] -> %s: TRANSFER_REFUSE, задание=%s%n",
                    workerId, message.getSender().getLocalName(), taskId);
        }
    }

    private void handleTransferProposal(ACLMessage message) {
        String[] fields = message.getContent().split("\\|", -1);
        int messageRound = Integer.parseInt(fields[1]);
        String taskId = Protocol.decode(fields[2]);
        if (messageRound == pendingOutgoingRound && taskId.equals(pendingOutgoingTaskId)) {
            send(message.getSender(), ACLMessage.ACCEPT_PROPOSAL,
                    "TRANSFER_ACCEPT|" + messageRound + "|" + Protocol.encode(taskId));
            System.out.printf("[%s] -> %s: TRANSFER_ACCEPT, задание=%s%n",
                    workerId, message.getSender().getLocalName(), taskId);
        }
    }

    private void handleTransferRefusal() {
        if (pendingOutgoingTaskId != null) {
            sendRoundDone(false);
        }
    }

    private void handleTransferAcceptance(ACLMessage message) {
        String[] fields = message.getContent().split("\\|", -1);
        int messageRound = Integer.parseInt(fields[1]);
        String taskId = Protocol.decode(fields[2]);
        if (messageRound != pendingIncomingRound || !taskId.equals(pendingIncomingTaskId)) {
            return;
        }
        ProductionTask task = tasks.get(taskId);
        if (task == null || assigned.containsKey(taskId)) {
            return;
        }
        assigned.put(taskId, task);
        System.out.printf("[%s] <- %s: TRANSFER_ACCEPT, задание=%s принято, загрузка=%.2f%n",
                workerId, message.getSender().getLocalName(), taskId, load());
        double newLoad = load();
        send(pendingIncomingSender, ACLMessage.INFORM,
                "TRANSFER_INFORM|" + messageRound + "|" + Protocol.encode(taskId) + "|" + newLoad);
        send(supervisor, ACLMessage.INFORM,
                "LOAD_STATE|" + messageRound + "|" + Protocol.encode(workerId) + "|" + newLoad);
        pendingIncomingTaskId = null;
        pendingIncomingSender = null;
        pendingIncomingRound = -1;
    }

    private void handleTransferInform(String content) {
        String[] fields = content.split("\\|", -1);
        int messageRound = Integer.parseInt(fields[1]);
        String taskId = Protocol.decode(fields[2]);
        if (messageRound == pendingOutgoingRound && assigned.remove(taskId) != null) {
            System.out.printf("[%s] <- worker: TRANSFER_INFORM, задание=%s передано, загрузка=%.2f%n",
                    workerId, taskId, load());
            sendRoundDone(true);
        }
    }

    private void sendRoundDone(boolean changed) {
        int completedRound = currentRound;
        pendingOutgoingTaskId = null;
        pendingOutgoingRound = -1;
        send(supervisor, ACLMessage.INFORM,
                "ROUND_DONE|" + Protocol.encode(workerId) + "|" + completedRound + "|" + load()
                        + "|" + changed);
    }

    private void sendReport() {
        send(supervisor, ACLMessage.INFORM,
                "REPORT|" + Protocol.encode(workerId) + "|" + load() + "|" + Protocol.ids(assigned.keySet()));
    }

    private double load() {
        double result = 0;
        for (ProductionTask task : assigned.values()) {
            result += task.getMinutesPerUnit();
        }
        return result;
    }

    private void send(AID recipient, int performative, String content) {
        ACLMessage message = new ACLMessage(performative);
        message.addReceiver(recipient);
        message.setContent(content);
        send(message);
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException ignored) {
            // Завершение агента не зависит от состояния DF.
        }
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
            if (content.startsWith("CONFIG|")) {
                handleConfig(message);
            } else if (content.startsWith("START_WORKERS|")) {
                handleStartWorkers(content);
            } else if (content.startsWith("CFP|")) {
                handleOperationCall(message);
            } else if (content.startsWith("ACCEPT_ASSIGNMENT|")) {
                handleAssignmentMessage(message);
            } else if (content.startsWith("OPTIMIZE_START")) {
                currentRound = -1;
            } else if (content.startsWith("OPTIMIZE_ROUND|")) {
                handleOptimizeRound(content);
            } else if (content.startsWith("LOAD|")) {
                handleLoad(content);
            } else if (content.startsWith("TRANSFER_CFP|")) {
                handleTransferCall(message);
            } else if (content.startsWith("TRANSFER_PROPOSE|")) {
                handleTransferProposal(message);
            } else if (content.startsWith("TRANSFER_REFUSE|")) {
                handleTransferRefusal();
            } else if (content.startsWith("TRANSFER_ACCEPT|")) {
                handleTransferAcceptance(message);
            } else if (content.startsWith("TRANSFER_INFORM|")) {
                handleTransferInform(content);
            } else if (content.equals("REPORT_REQUEST")) {
                sendReport();
            } else if (content.equals("STOP")) {
                sendReport();
                doDelete();
            }
        }

        private void handleAssignmentMessage(ACLMessage message) {
            String[] fields = message.getContent().split("\\|", -1);
            String operationId = Protocol.decode(fields[1]);
            Set<String> acceptedIds = Protocol.parseIds(fields.length > 2 ? fields[2] : "");
            List<String> addedIds = new ArrayList<String>();
            for (String taskId : acceptedIds) {
                ProductionTask task = tasks.get(taskId);
                if (task != null && profile.canPerform(task.getRequiredSkill()) && !assigned.containsKey(taskId)) {
                    assigned.put(taskId, task);
                    addedIds.add(taskId);
                }
            }
            System.out.printf("[%s] <- %s: ACCEPT_ASSIGNMENT, принято=%d, загрузка=%.2f%n",
                    workerId, message.getSender().getLocalName(), addedIds.size(), load());
            send(message.getSender(), ACLMessage.INFORM,
                    "ASSIGN_ACK|" + Protocol.encode(operationId) + "|" + Protocol.encode(workerId)
                            + "|" + Protocol.ids(addedIds));
        }
    }
}
