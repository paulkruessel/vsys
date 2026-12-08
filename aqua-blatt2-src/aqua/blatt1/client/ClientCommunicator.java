package aqua.blatt1.client;

import java.net.InetSocketAddress;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.TimeUnit;

import messaging.Endpoint;
import messaging.Message;
import aqua.blatt1.broker.SecureEndpoint;
import aqua.blatt1.common.FishModel;
import aqua.blatt1.common.Properties;
import aqua.blatt1.common.msgtypes.*;

public class ClientCommunicator {
	private final SecureEndpoint endpoint;

	public ClientCommunicator() {
		endpoint = new SecureEndpoint();
	}

	public class ClientForwarder {
		private final InetSocketAddress broker;

		private ClientForwarder() {
			this.broker = new InetSocketAddress(Properties.HOST, Properties.PORT);
		}

		public void register() {
			endpoint.send(broker, new RegisterRequest());
		}

		public void deregister(String id) {
			endpoint.send(broker, new DeregisterRequest(id));
		}

		public void handOff(FishModel fish, InetSocketAddress neighbour) {
			endpoint.send(neighbour, new HandoffRequest(fish));
		}

		public void sendToken(InetSocketAddress neighbour) {
			endpoint.send(neighbour, new Token());
		}

		public void sendSnapshotMarker(InetSocketAddress neighbour) {
			endpoint.send(neighbour, new SnapshotMarker());
		}

		public void sendCollectSnapshotToken(CollectSnapshotToken token, InetSocketAddress neighbour) {
			endpoint.send(neighbour, token);
		}

		public void sendLocationRequest(LocationRequest token, InetSocketAddress neighbour) {
			endpoint.send(neighbour, token);
		}

		public void sendNameResolutionRequest(NameResolutionRequest request) {
			endpoint.send(broker, request);
		}

		public void sendLocationUpdate(LocationUpdate token, InetSocketAddress target) {
			endpoint.send(target, token);
		}
	}

	public class ClientReceiver extends Thread {
		private final TankModel tankModel;
		private final ClientForwarder forwarder = new ClientForwarder();
		private final Timer registrationTimer = new Timer("RegistrationTimer", true);
		private TimerTask registrationTask;
		private String registeredId;

		private ClientReceiver(TankModel tankModel) {
			this.tankModel = tankModel;
		}

		@Override
		public void run() {
			while (!isInterrupted()) {
				Message msg = endpoint.blockingReceive();

				if (msg.getPayload() instanceof RegisterResponse) {
					RegisterResponse response = (RegisterResponse) msg.getPayload();
					scheduleReregistration(response.getLease());
					if (!response.getId().equals(registeredId)) {
						tankModel.onRegistration(response.getId());
						registeredId = response.getId();
					}
				}

				if (msg.getPayload() instanceof HandoffRequest)
					tankModel.receiveFish(((HandoffRequest) msg.getPayload()).getFish(), msg.getSender());

				if (msg.getPayload() instanceof NeighbourUpdate) {
					tankModel.updateNeighbor(((NeighbourUpdate) msg.getPayload()).getDirection(), ((NeighbourUpdate) msg.getPayload()).getNewNeighborAddress());
				}

				if (msg.getPayload() instanceof Token) {
					tankModel.receiveToken();
				}

				if (msg.getPayload() instanceof SnapshotMarker) {
					tankModel.receiveSnapshotMarker(msg.getSender());
				}

				if (msg.getPayload() instanceof CollectSnapshotToken) {
					tankModel.receiveCollectSnapshotToken((CollectSnapshotToken) msg.getPayload());
				}

				if (msg.getPayload() instanceof LocationRequest) {
					tankModel.locateFishLocally(((LocationRequest) msg.getPayload()).getFishId());
				}

				if (msg.getPayload() instanceof LocationUpdate) {
					LocationUpdate update = (LocationUpdate) msg.getPayload();
					tankModel.receiveLocationUpdate(update.getFishId(), msg.getSender());
				}

				if (msg.getPayload() instanceof NameResolutionResponse) {
					NameResolutionResponse response = (NameResolutionResponse) msg.getPayload();
					tankModel.receiveNameResolutionResponse(response.getRequestId(), response.getTankAddress());

				}

			}
			registrationTimer.cancel();
			System.out.println("Receiver stopped.");
		}

		private void scheduleReregistration(int leaseSeconds) {
			if (registrationTask != null) {
				registrationTask.cancel();
			}

			long delay = TimeUnit.SECONDS.toMillis(leaseSeconds) / 2;
			registrationTask = new TimerTask() {
				@Override
				public void run() {
					forwarder.register();
				}
			};
			registrationTimer.schedule(registrationTask, delay);
		}
	}

	public ClientForwarder newClientForwarder() {
		return new ClientForwarder();
	}

	public ClientReceiver newClientReceiver(TankModel tankModel) {
		return new ClientReceiver(tankModel);
	}

}
