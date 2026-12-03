package aqua.blatt1.broker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/*
 * This class is not thread-safe and hence must be used in a thread-safe way, e.g. thread confined or 
 * externally synchronized. 
 */

public class ClientCollection<T> {
	private class Client {
		final String id;
		final T client;
		long timestamp;

		Client(String id, T client, long timestamp) {
			this.id = id;
			this.client = client;
			this.timestamp = timestamp;
		}

		public void updateTimestamp() {
			timestamp = System.currentTimeMillis();
		}
	}

	private final List<Client> clients;
	private final Map<String, Client> clientMap;

	public ClientCollection() {
		clients = new ArrayList<Client>();
		clientMap = new HashMap<>();
	}

	public ClientCollection<T> add(String id, T client) {
		long timestamp = System.currentTimeMillis();
		Client newClient = new Client(id, client, timestamp);
		clients.add(newClient);
		clientMap.put(id, newClient);
		return this;
	}

	public ClientCollection<T> remove(int index) {
		Client clientToRemove = clients.remove(index);
		clientMap.remove(clientToRemove.id);
		return this;
	}

	public int indexOf(String id) {
		for (int i = 0; i < clients.size(); i++)
			if (clients.get(i).id.equals(id))
				return i;
		return -1;
	}

	public int indexOf(T client) {
		for (int i = 0; i < clients.size(); i++)
			if (clients.get(i).client.equals(client))
				return i;
		return -1;
	}

	public T getClientByIndex(int index) {
		return clients.get(index).client;
	}

	public T getClientById(String id) {
		return clientMap.get(id).client;
	}

	public int size() {
		return clients.size();
	}

	public T getLeftNeighorOf(int index) {
		return index == 0 ? clients.get(clients.size() - 1).client : clients.get(index - 1).client;
	}

	public T getRightNeighorOf(int index) {
		return index < clients.size() - 1 ? clients.get(index + 1).client : clients.get(0).client;
	}

	public boolean contains(T client) {
		return this.indexOf(client) != -1;
	}

	public String getClientId(T client) {
		return clients.stream().filter(c -> c.client.equals(client)).findFirst().get().id;
	}

	public void updateTimestamp(T client) {
		Client clientToUpdate = clients.get(indexOf(client));
		clientToUpdate.updateTimestamp();
	}

	public List<String> getOldClients(long leaseTime) {
		return clients.stream().filter(c -> System.currentTimeMillis() - c.timestamp > leaseTime).map(c -> c.id).toList();
	}

}
