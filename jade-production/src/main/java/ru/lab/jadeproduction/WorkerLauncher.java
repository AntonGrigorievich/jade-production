package ru.lab.jadeproduction;

import jade.core.Profile;
import jade.core.ProfileImpl;
import jade.core.Runtime;
import jade.wrapper.AgentController;
import jade.wrapper.ContainerController;
import ru.lab.jadeproduction.agent.WorkerAgent;

public final class WorkerLauncher {
    private WorkerLauncher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException("Использование: WorkerLauncher <server-host> <worker-id> [port]");
        }
        String host = args[0];
        String workerId = args[1];
        String port = args.length >= 3 ? args[2] : "1099";
        ProfileImpl profile = new ProfileImpl(false);
        profile.setParameter(Profile.MAIN_HOST, host);
        profile.setParameter(Profile.MAIN_PORT, port);
        Runtime runtime = Runtime.instance();
        ContainerController container = runtime.createAgentContainer(profile);
        AgentController worker = container.createNewAgent(workerId, WorkerAgent.class.getName(),
                new Object[]{workerId});
        worker.start();
        System.out.println("Клиент JADE подключён к " + host + ", агент " + workerId + " запущен");
    }
}
