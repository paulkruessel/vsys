package aqua.blatt1.client;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;

import aqua.blatt1.common.Direction;
import aqua.blatt1.common.FishModel;
import aqua.blatt1.common.msgtypes.SnapshotToken;
import aqua.blatt4.client.RecordingMode;

public class TankModelImpl implements TankModel {

	protected static final int MAX_FISHIES = 5;
	protected static final Random rand = new Random();
	protected volatile String id;
	protected final Set<FishModel> fishies;
	protected int fishCounter = 0;
	protected final ClientCommunicator.ClientForwarder forwarder;

	private InetSocketAddress leftNeighbor;
	private InetSocketAddress rightNeighbor;

	private static final boolean TOKEN_ENABLED = Boolean.parseBoolean(System.getProperty("aqua.token", "true"));
	private boolean hasToken = false;
	private final Timer timer = new Timer(true);
	private TimerTask tokenTimer;

	// Blatt 4
	private int localState;
	private RecordingMode recordingMode = RecordingMode.IDLE;
	private boolean isInitiator = false;
	private boolean localSnapshotTaken = false;
	private boolean localSnapshotDone = false;
	private SnapshotToken snapshotToken;

	private boolean globalSnapshotFlag = false;
	private int globalSnapshot;

	// Blatt 5
	private final Map<String, Optional<InetSocketAddress>> homeAgent = new ConcurrentHashMap<>();

	// Blatt 6
	private TimerTask leaseTimer;
	private final double leaseTimeBufferRelative = 0.2;
	private boolean isFirstRegister = true;

	public TankModelImpl(ClientCommunicator.ClientForwarder forwarder) {
		this.fishies = Collections.newSetFromMap(new ConcurrentHashMap<FishModel, Boolean>());
		this.forwarder = forwarder;
	}

	@Override 
	public synchronized void updateNeighbor(Direction direction, InetSocketAddress address) {
		if (direction == Direction.LEFT) {
			this.leftNeighbor = address;
		} else if (direction == Direction.RIGHT) {
			this.rightNeighbor = address;
		}
	}
	@Override
	synchronized public void onRegistration(String id, long leaseTime) {
		this.id = id;
		if (isFirstRegister) {
			newFish(WIDTH - FishModel.getXSize(), rand.nextInt(HEIGHT - FishModel.getYSize()));
			isFirstRegister = false;
		}
		this.leaseTimer = new TimerTask() {
			@Override 
			public void run() {
				synchronized (TankModelImpl.this) {
					forwarder.register();
				}
			}
		};
		double timerDuration = leaseTime - leaseTime * leaseTimeBufferRelative ;
		this.timer.schedule(leaseTimer, (long) timerDuration);
	}

	@Override
	public synchronized void newFish(int x, int y) {
		if (fishies.size() < MAX_FISHIES) {
			x = x > WIDTH - FishModel.getXSize() - 1 ? WIDTH - FishModel.getXSize() - 1 : x;
			y = y > HEIGHT - FishModel.getYSize() ? HEIGHT - FishModel.getYSize() : y;

			FishModel fish = new FishModel("fish" + (++fishCounter) + "@" + getId(), x, y,
					rand.nextBoolean() ? Direction.LEFT : Direction.RIGHT);
			
			homeAgent.put(fish.getId(), Optional.empty());
			fishies.add(fish);
		}
	}

	@Override
	synchronized public void receiveFish(FishModel fish) {
		fish.setToStart();
		fishies.add(fish);

		if (homeAgent.containsKey(fish.getId())) {
			homeAgent.put(fish.getId(), Optional.empty());
		} else {
			forwarder.sendNameResolveRequest(fish.getTankId(), fish.getId());
		}

		if (localSnapshotTaken && !localSnapshotDone) {
			RecordingMode from = (fish.getDirection() == Direction.RIGHT)
				? RecordingMode.LEFT
				: RecordingMode.RIGHT;

			if (recordingMode == RecordingMode.BOTH || recordingMode == from) {
				localState++;
			}
		}
	}

	public String getId() {
		return id;
	}

	public synchronized int getFishCounter() {
		return fishCounter;
	}

	public synchronized Iterator<FishModel> iterator() {
		return fishies.iterator();
	}

	private synchronized void updateFishies() {
		for (Iterator<FishModel> it = iterator(); it.hasNext();) {
			FishModel fish = it.next();

			fish.update();

			if (fish.hitsEdge()) {
				InetSocketAddress target = fish.getDirection() == Direction.LEFT ? leftNeighbor : rightNeighbor;
				if (hasToken() && target != null) {
					forwarder.handOff(fish, target);
				} else {
					fish.reverse();
				}
			}

			if (fish.disappears())
				it.remove();
		}
	}

	@Override
	public void locateFishGlobally(String fishId) {
		Optional<InetSocketAddress> location = homeAgent.get(fishId);
		if (location == null) {
			return;
		}
		if (location.isEmpty()) {
			locateFishLocally(fishId);
		} else {
			forwarder.sendLocationRequest(location.get(), fishId);
		}
	}

	@Override
	public void locateFishLocally(String fishId) {
		fishies.stream()
			.filter(f -> f.getId().equals(fishId))
			.findFirst()
			.ifPresent(FishModel::toggle);
	}

	@Override
	public void receiveNameResolutionResponse(String requestId, InetSocketAddress address) {
		forwarder.sendLocationUpdate(address, requestId);
	}

	@Override
	public void receiveLocationUpdate(String fishId, InetSocketAddress sender) {
		homeAgent.put(fishId, Optional.of(sender));
	}

	@Override
	public void start() {
		forwarder.register();
	}

	@Override
	public void update() {
		updateFishies();
	}

	@Override
	public synchronized void finish() {
		timer.cancel();
		hasToken = false;
		forwarder.sendToken(leftNeighbor);
		forwarder.deregister(id);
	}

	@Override
	synchronized public void receiveToken() {
		hasToken = true;

		tokenTimer = new TimerTask() {
			@Override 
			public void run() {
				synchronized (TankModelImpl.this) {
					hasToken = false;
					forwarder.sendToken(leftNeighbor);
				}
			}
    	};

		timer.schedule(tokenTimer, 2000L);
		
	}

	@Override
	public synchronized boolean hasToken() {
		return !TOKEN_ENABLED || hasToken;
	}

	@Override
	public synchronized void initiateSnapshot() {
		if (localSnapshotTaken) return;

		localState = (int) fishies.stream().filter(f -> !f.isDeparting()).count();
		isInitiator = true;
		localSnapshotTaken = true;
		recordingMode = RecordingMode.BOTH;

		forwarder.sendSnapshotMarker(leftNeighbor);
		forwarder.sendSnapshotMarker(rightNeighbor);
	}

	@Override
	public synchronized void receiveSnapshotMarker(InetSocketAddress sender) {

		RecordingMode channel;
		RecordingMode otherChannel;
		if (sender.equals(leftNeighbor)) {
			channel = RecordingMode.LEFT;
			otherChannel = RecordingMode.RIGHT;
		} else {
			channel = RecordingMode.RIGHT;
			otherChannel = RecordingMode.LEFT;
		}

		if (!localSnapshotTaken) {
			localSnapshotTaken = true;
			localState = (int) fishies.stream().filter(f -> !f.isDeparting()).count();

			recordingMode = otherChannel;
			forwarder.sendSnapshotMarker(leftNeighbor);
			forwarder.sendSnapshotMarker(rightNeighbor);
		} else if (recordingMode == RecordingMode.BOTH) {
			recordingMode = otherChannel;
		} else if (recordingMode == channel || leftNeighbor.equals(rightNeighbor) ) {
			recordingMode = RecordingMode.IDLE;
		}

		if (!localSnapshotDone && recordingMode == RecordingMode.IDLE) {
			localSnapshotDone = true;

			if (isInitiator) {
				forwarder.sendSnapshotToken(leftNeighbor, new SnapshotToken(this.id, localState));
			} else if (this.snapshotToken != null) {
				this.snapshotToken.setSum(this.snapshotToken.getSum() + localState);
				forwarder.sendSnapshotToken(leftNeighbor, this.snapshotToken);
				resetSnapshot();
			}
		}
	}

	@Override
	public synchronized void receiveSnapshotToken(SnapshotToken token) {
		if (token.getInitiatorId().equals(id)) {
			globalSnapshot = token.getSum();
			globalSnapshotFlag = true;
			resetSnapshot();
			return;
		}

		if (localSnapshotDone) {
			token.setSum(token.getSum() + localState);
			forwarder.sendSnapshotToken(leftNeighbor, token);
			resetSnapshot();
		} else {
			snapshotToken = token;
		}
	}

	@Override 
	public synchronized int getGlobalSnapshot() {
		return globalSnapshot;
	}

	@Override
	public synchronized boolean checkAndClearGlobalSnapshotFlag() {
        boolean flag = globalSnapshotFlag;
		globalSnapshotFlag = false;
		return flag;
    }

	private void resetSnapshot() {
		localState = 0;
		recordingMode = RecordingMode.IDLE;
		isInitiator = false;
		localSnapshotTaken = false;
		localSnapshotDone = false;
		snapshotToken = null;
	}

}