package com.example.user_tracker.ui.theme;

import android.util.Log;

import br.ufma.lsdi.cddl.Connection;
import br.ufma.lsdi.cddl.ConnectionFactory;
import br.ufma.lsdi.cddl.listeners.IConnectionListener;
import br.ufma.lsdi.cddl.network.ConnectionImpl;

public class ConnectionExternalBroker {

    private static final ConnectionImpl connection = ConnectionFactory.createConnection();

    public static void connect(String host) {
        connection.setClientId("app-test");
        connection.setHost(host);
        connection.setPublishConnectionChangedStatus(true);
        connection.setEnableIntermediateBuffer(true);
        connection.addConnectionListener(connectionListener);
        connection.connect();
    }

    public static void reconnect(String host) {
        connection.disconnect();
        connection.setHost(host);
        connection.connect();
    }

    public static void disconnect() {
        if(connection.isConnected())
            connection.disconnect();
    }

    public static boolean isConnected() {
        return connection.isConnected();
    }

    public static Connection getConnection() {
        return connection;
    }

    private static final IConnectionListener connectionListener = new IConnectionListener() {
        @Override
        public void onConnectionEstablished() {
            Log.d(null, "Conexão estabelecida.");
        }

        @Override
        public void onConnectionEstablishmentFailed() {
            Log.d(null, "Falha na conexão.");
        }

        @Override
        public void onConnectionLost() {
            Log.d(null, "Conexão perdida.");
        }

        @Override
        public void onDisconnectedNormally() {
            Log.d(null, "Uma disconexão normal ocorreu.");
        }
    };
}
