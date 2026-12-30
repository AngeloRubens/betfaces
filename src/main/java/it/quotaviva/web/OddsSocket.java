package it.quotaviva.web;

import jakarta.inject.Inject;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;

/**
 * Public odds push. The connection carries no node-specific identifier and needs no prior page from
 * this node: any node can accept it, which is why {@code o:socket} is not used here. The data is the
 * same for everybody and messages from clients are never read (most runtimes close the connection, Quarkus ignores
 * small ones), so there is nothing to authorise.
 */
@ServerEndpoint("/ws/odds")
public class OddsSocket {

    @Inject
    private OddsBroadcaster broadcaster;

    @OnOpen
    public void open(Session session) {
        broadcaster.add(session);
    }

    @OnClose
    public void close(Session session) {
        broadcaster.remove(session);
    }

    @OnError
    public void error(Session session, Throwable error) {
        broadcaster.remove(session);
        OddsBroadcaster.close(session, "Connection error");
    }
}
