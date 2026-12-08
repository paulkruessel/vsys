package aqua.blatt1.broker;

import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import javax.swing.JOptionPane;

import aqua.blatt1.common.FishModel;
import aqua.blatt1.common.msgtypes.DeregisterRequest;
import aqua.blatt1.common.msgtypes.HandoffRequest;
import aqua.blatt1.common.msgtypes.NameResolutionRequest;
import aqua.blatt1.common.msgtypes.NameResolutionResponse;
import aqua.blatt1.common.msgtypes.NeighbourUpdate;
import aqua.blatt1.common.msgtypes.RegisterRequest;
import aqua.blatt1.common.msgtypes.RegisterResponse;
import aqua.blatt1.common.msgtypes.Token;
import messaging.Endpoint;
import messaging.Message;
import aqua.blatt1.common.Direction;

public class Broker {
    private static final int LEASE_SECONDS = 10;
    private static final long LEASE_CHECK_INTERVAL_MILLIS = 1000L;

    private ClientCollection<InetSocketAddress> clients;
    private final SecureEndpoint ENDPOINT = new SecureEndpoint(4711);
    private final Timer leaseTimer = new Timer("LeaseExpirationTimer", true);
    private int idCounter = 0;
    private boolean isFirstClient = true;

    private boolean stopRequested = false;
    private ReadWriteLock rwLock = new ReentrantReadWriteLock();

    private Thread stopThread;

    public Broker() {
        clients = new ClientCollection<InetSocketAddress>();

        leaseTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                deregisterExpiredClients();
            }
        }, LEASE_CHECK_INTERVAL_MILLIS, LEASE_CHECK_INTERVAL_MILLIS);

        stopThread = new Thread(() -> {
            try {
                JOptionPane.showMessageDialog(null, "Press OK button to stop server!");
            } catch (Exception e) {
                e.printStackTrace();
            }
            stopRequested = true;
            System.exit(0);
        });

        stopThread.start();
    }

    public void broker() {
        ExecutorService executor = Executors.newFixedThreadPool(4);

        while (!stopRequested) {
            Message msg = ENDPOINT.blockingReceive();
            BrokerTask bt = new BrokerTask(msg);
            executor.execute(bt);
        }
        executor.shutdown();
        leaseTimer.cancel();
    }

    private void register(Message msg) {
        rwLock.writeLock().lock();
        try {
            InetSocketAddress addr = msg.getSender();
            int existingIndex = clients.indexOf(addr);
            if (existingIndex >= 0) {
                clients.updateRegistrationTimestamp(existingIndex);
                ENDPOINT.send(addr, new RegisterResponse(clients.getId(existingIndex), LEASE_SECONDS));
                return;
            }

            String id = "Tank" + idCounter++;

            clients.add(id, addr);

            RegisterResponse regRes = new RegisterResponse(id, LEASE_SECONDS);
            ENDPOINT.send(addr, regRes);

            // Send new neighbor update to the clients
            int newClientIndex = clients.indexOf(id);
            InetSocketAddress leftNeighbour = clients.getLeftNeighorOf(newClientIndex);
            InetSocketAddress rightNeighbour = clients.getRightNeighorOf(newClientIndex);
            
            //an den neuen
            ENDPOINT.send(addr, new NeighbourUpdate(rightNeighbour, Direction.RIGHT));
            ENDPOINT.send(addr, new NeighbourUpdate(leftNeighbour, Direction.LEFT));

            //an den linken Nachbarn
            ENDPOINT.send(leftNeighbour, new NeighbourUpdate(addr, Direction.RIGHT));
            // Unnötig? Der Linke Nachbarn vom linken Nachbarn ändert sich ja nicht.
            ENDPOINT.send(leftNeighbour, new NeighbourUpdate(clients.getLeftNeighorOf(clients.indexOf(leftNeighbour)), Direction.LEFT));  

            //an den rechten Nachbarn
            // Hier genauso?
            ENDPOINT.send(rightNeighbour, new NeighbourUpdate(clients.getRightNeighorOf(clients.indexOf(rightNeighbour)), Direction.RIGHT));
            ENDPOINT.send(rightNeighbour, new NeighbourUpdate(addr, Direction.LEFT));

            if (isFirstClient) {
                isFirstClient = false;
                ENDPOINT.send(addr, new Token());
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private void deregister(Message msg) {
        rwLock.writeLock().lock();
        try {
            DeregisterRequest req = (DeregisterRequest) msg.getPayload();
            deregisterClient(req.getId());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private void deregisterExpiredClients() {
        rwLock.writeLock().lock();
        try {
            long now = System.currentTimeMillis();
            long leaseMillis = LEASE_SECONDS * 1000L;
            for (int i = clients.size() - 1; i >= 0; i--) {
                if (now - clients.getRegistrationTimestamp(i) >= leaseMillis) {
                    deregisterClient(clients.getId(i));
                }
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private void deregisterClient(String id) {
        int index = clients.indexOf(id);
        if (index < 0) {
            return;
        }

        InetSocketAddress leftNeighbour = clients.getLeftNeighorOf(index);
        InetSocketAddress rightNeighbour = clients.getRightNeighorOf(index);

        clients.remove(index);

        if (clients.size() == 0) {
            isFirstClient = true;
            return;
        }

        ENDPOINT.send(rightNeighbour, new NeighbourUpdate(leftNeighbour, Direction.LEFT));
        ENDPOINT.send(rightNeighbour, new NeighbourUpdate(clients.getRightNeighorOf(clients.indexOf(rightNeighbour)), Direction.RIGHT));
        ENDPOINT.send(leftNeighbour, new NeighbourUpdate(clients.getLeftNeighorOf(clients.indexOf(leftNeighbour)), Direction.LEFT));
        ENDPOINT.send(leftNeighbour, new NeighbourUpdate(rightNeighbour, Direction.RIGHT));
    }

    private void handoffFish(Message msg) {
        HandoffRequest req = (HandoffRequest) msg.getPayload();
        FishModel fish = req.getFish();
        Direction dir = fish.getDirection();
        InetSocketAddress addr = msg.getSender();
        int index = clients.indexOf(addr);

        if (dir == Direction.LEFT) {
            int leftIndex = (index == 0) ? clients.size() - 1 : index - 1;
            InetSocketAddress leftAddr = (InetSocketAddress) clients.getClient(leftIndex);
            ENDPOINT.send(leftAddr, req);
        } else {
            int rightIndex = (index == clients.size() - 1) ? 0 : index + 1;
            InetSocketAddress rightAddr = (InetSocketAddress) clients.getClient(rightIndex);
            ENDPOINT.send(rightAddr, req);
        }
    }

    private void readAndUseData(Message msg) {
        rwLock.readLock().lock();
        try {
            handoffFish(msg);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    private void createAndSendNameResolutionResponse(Message msg) {
        NameResolutionRequest req = (NameResolutionRequest) msg.getPayload();
        InetSocketAddress tankAddress = null;
        rwLock.readLock().lock();
        try {
            int index = clients.indexOf(req.getTankId());
            if (index >= 0) {
                tankAddress = clients.getClient(index);
            }
        } finally {
            rwLock.readLock().unlock();
        }
        ENDPOINT.send(msg.getSender(), new NameResolutionResponse(tankAddress, req.getRequestId()));
    }

    private class BrokerTask implements Runnable {
        private final Message msg;

        public BrokerTask(Message msg) {
            this.msg = msg;
        }

        public void run() {
            if (msg.getPayload() instanceof RegisterRequest) {
                register(msg);
            }
            if (msg.getPayload() instanceof DeregisterRequest) {
                deregister(msg);
            }
            if (msg.getPayload() instanceof HandoffRequest) {
                readAndUseData(msg);
            }
            if (msg.getPayload() instanceof PoisonPill) {
                System.exit(0);
            }
            if (msg.getPayload() instanceof NameResolutionRequest) {
                createAndSendNameResolutionResponse(msg);
            }
        }
    }

}
