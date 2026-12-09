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
import ru.lab.jadeproduction.model.ProductionTask;
import ru.lab.jadeproduction.protocol.Protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Представляет одну однородную технологическую операцию. */
public final class OperationAgent extends Agent {
    private static final int ROUND_TIMEOUT_TICKS = 15;

    private String operationId;
    private String supervisorId;
    private List<ProductionTask> operationTasks;
    private final Map<String, ProductionTask> tasksById = new LinkedHashMap<String, ProductionTask>();
    private final List<String> remainingTaskIds = new ArrayList<String>();
    private final Map<String, AID> workers = new LinkedHashMap<String, AID>();
    private final Set<String> activeWorkerIds = new LinkedHashSet<String>();
    private final Map<String, Proposal> proposals = new LinkedHashMap<String, Proposal>();
    private final Map<String, List<String>> pendingAssignments = new LinkedHashMap<String, List<String>>();
    private final Set<String> roundAssignedIds = new LinkedHashSet<String>();
    private AID supervisor;
    private String requiredSkill;
    private double minutesPerUnit;
    private int ticks;
    private int roundStartedAt;
    private boolean started;
    private boolean waitingForResponses;
    private boolean waitingForAcknowledgements;

    @Override
    protected void setup() {
        Object[] arguments = getArguments();
        operationId = arguments.length == 0 ? getLocalName() : String.valueOf(arguments[0]);
        String encodedTasks = arguments.length < 2 ? "" : String.valueOf(arguments[1]);
        supervisorId = arguments.length < 3 ? "supervisor" : String.valueOf(arguments[2]);
        operationTasks = Protocol.parseTasks(encodedTasks);
        for (ProductionTask task : operationTasks) {
            tasksById.put(task.getId(), task);
            remainingTaskIds.add(task.getId());
        }
        Collections.sort(remainingTaskIds);
        if (!operationTasks.isEmpty()) {
            requiredSkill = operationTasks.get(0).getRequiredSkill();
            minutesPerUnit = operationTasks.get(0).getMinutesPerUnit();
        }
        supervisor = new AID(supervisorId, AID.ISLOCALNAME);
        registerInDirectory();
        addBehaviour(new MessageLoop());
        addBehaviour(new Watchdog(this, 1000));
        System.out.println("[" + operationId + "] операционный агент запущен, заданий " + operationTasks.size());
    }

    private void registerInDirectory() {
        DFAgentDescription description = new DFAgentDescription();
        description.setName(getAID());
        ServiceDescription service = new ServiceDescription();
        service.setType("production-operation");
        service.setName(operationId);
        description.addServices(service);
        try {
            DFService.register(this, description);
        } catch (FIPAException exception) {
            throw new IllegalStateException("Не удалось зарегистрировать операционный агент", exception);
        }
    }

    private void handleBegin(String content) {
        String[] fields = content.split("\\|", -1);
        activeWorkerIds.clear();
        activeWorkerIds.addAll(Protocol.parseIds(fields[1]));
        for (String workerId : activeWorkerIds) {
            workers.put(workerId, new AID(workerId, AID.ISLOCALNAME));
        }
        started = true;
        System.out.println("[" + operationId + "] начато распределение среди " + activeWorkerIds);
        discoverWorkers();
    }

    private void discoverWorkers() {
        if (!started || waitingForResponses || waitingForAcknowledgements) {
            return;
        }
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription service = new ServiceDescription();
        service.setType("production-worker");
        template.addServices(service);
        try {
            for (DFAgentDescription description : DFService.search(this, template)) {
                String id = description.getName().getLocalName();
                if (activeWorkerIds.contains(id)) {
                    workers.put(id, description.getName());
                }
            }
        } catch (FIPAException exception) {
            System.err.println("[" + operationId + "] ошибка поиска рабочих: " + exception.getMessage());
        }
        if (workers.keySet().containsAll(activeWorkerIds)) {
            requestProposals();
        }
    }

    private void requestProposals() {
        if (remainingTaskIds.isEmpty()) {
            finish();
            return;
        }
        proposals.clear();
        pendingAssignments.clear();
        roundAssignedIds.clear();
        waitingForResponses = true;
        roundStartedAt = ticks;
        System.out.println("[" + operationId + "] CFP, остаток " + remainingTaskIds.size());
        String taskIds = Protocol.ids(remainingTaskIds);
        for (String workerId : activeWorkerIds) {
            send(workers.get(workerId), ACLMessage.CFP,
                    "CFP|" + Protocol.encode(operationId) + "|" + Protocol.encode(requiredSkill)
                            + "|" + minutesPerUnit + "|" + remainingTaskIds.size() + "|" + taskIds);
            System.out.printf("[%s] -> %s: CFP, потребность=%d%n", operationId, workerId, remainingTaskIds.size());
        }
    }

    private void handleProposal(String content) {
        String[] fields = content.split("\\|", -1);
        String opId = Protocol.decode(fields[1]);
        if (!operationId.equals(opId) || !waitingForResponses) {
            return;
        }
        String workerId = Protocol.decode(fields[2]);
        int quantity = Integer.parseInt(fields[3]);
        double currentLoad = Double.parseDouble(fields[4]);
        proposals.put(workerId, new Proposal(workerId, quantity, currentLoad));
        System.out.printf("[%s] <- %s: PROPOSE, количество=%d, загрузка=%.2f%n",
                operationId, workerId, quantity, currentLoad);
        if (proposals.size() >= activeWorkerIds.size()) {
            allocateProposals();
        }
    }

    private void handleRefusal(String content) {
        String[] fields = content.split("\\|", -1);
        String opId = Protocol.decode(fields[1]);
        if (!operationId.equals(opId) || !waitingForResponses) {
            return;
        }
        String workerId = Protocol.decode(fields[2]);
        proposals.put(workerId, new Proposal(workerId, 0, Double.MAX_VALUE));
        System.out.printf("[%s] <- %s: REFUSE%n", operationId, workerId);
        if (proposals.size() >= activeWorkerIds.size()) {
            allocateProposals();
        }
    }

    private void allocateProposals() {
        waitingForResponses = false;
        List<Proposal> ordered = new ArrayList<Proposal>(proposals.values());
        Collections.sort(ordered, Comparator.comparingDouble(Proposal::getCurrentLoad));
        int nextTaskIndex = 0;
        for (Proposal proposal : ordered) {
            int acceptedQuantity = Math.min(proposal.quantity, remainingTaskIds.size() - nextTaskIndex);
            if (acceptedQuantity <= 0) {
                continue;
            }
            List<String> taskIds = new ArrayList<String>(remainingTaskIds.subList(nextTaskIndex,
                    nextTaskIndex + acceptedQuantity));
            nextTaskIndex += acceptedQuantity;
            pendingAssignments.put(proposal.workerId, taskIds);
            roundAssignedIds.addAll(taskIds);
            send(workers.get(proposal.workerId), ACLMessage.ACCEPT_PROPOSAL,
                    "ACCEPT_ASSIGNMENT|" + Protocol.encode(operationId) + "|" + Protocol.ids(taskIds));
            System.out.printf("[%s] -> %s: ACCEPT_ASSIGNMENT, количество=%d%n",
                    operationId, proposal.workerId, acceptedQuantity);
        }
        if (pendingAssignments.isEmpty()) {
            finish();
            return;
        }
        waitingForAcknowledgements = true;
    }

    private void handleAssignmentAck(String content) {
        String[] fields = content.split("\\|", -1);
        String opId = Protocol.decode(fields[1]);
        if (!operationId.equals(opId) || !waitingForAcknowledgements) {
            return;
        }
        String workerId = Protocol.decode(fields[2]);
        roundAssignedIds.addAll(fields.length > 3 ? Protocol.parseIds(fields[3])
                : Collections.<String>emptySet());
        pendingAssignments.remove(workerId);
        System.out.printf("[%s] <- %s: ASSIGN_ACK, количество=%d%n",
                operationId, workerId, fields.length > 3 ? Protocol.parseIds(fields[3]).size() : 0);
        if (pendingAssignments.isEmpty()) {
            remainingTaskIds.removeAll(roundAssignedIds);
            roundAssignedIds.clear();
            waitingForAcknowledgements = false;
            if (remainingTaskIds.isEmpty()) {
                finish();
            } else {
                requestProposals();
            }
        }
    }

    private void finish() {
        waitingForResponses = false;
        waitingForAcknowledgements = false;
        send(supervisor, ACLMessage.INFORM, "OP_DONE|" + Protocol.encode(operationId)
                + "|" + remainingTaskIds.size());
        System.out.println("[" + operationId + "] завершён, остаток " + remainingTaskIds.size());
        doDelete();
    }

    private void checkTimeout() {
        if (started && (waitingForResponses || waitingForAcknowledgements)
                && ticks - roundStartedAt > ROUND_TIMEOUT_TICKS) {
            System.err.println("[" + operationId + "] тайм-аут переговоров");
            finish();
        }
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
            if (content.startsWith("BEGIN|")) {
                handleBegin(content);
            } else if (content.startsWith("PROPOSE|")) {
                handleProposal(content);
            } else if (content.startsWith("REFUSE|")) {
                handleRefusal(content);
            } else if (content.startsWith("ASSIGN_ACK|")) {
                handleAssignmentAck(content);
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
            discoverWorkers();
            checkTimeout();
        }
    }

    private static final class Proposal {
        private final String workerId;
        private final int quantity;
        private final double currentLoad;

        private Proposal(String workerId, int quantity, double currentLoad) {
            this.workerId = workerId;
            this.quantity = quantity;
            this.currentLoad = currentLoad;
        }

        private double getCurrentLoad() {
            return currentLoad;
        }
    }
}
