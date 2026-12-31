package it.betfaces.web;

import jakarta.inject.Inject;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;

/**
 * Public odds push. A client says which match slots it wants, and receives only those. The connection
 * carries no node-specific identifier and needs no prior page from this node: any node can accept it,
 * which is why {@code o:socket} is not used here. The data is the same for everybody, so there is
 * nothing to authorise; what a client sends is checked strictly and kept only with its connection.
 */
@ServerEndpoint("/ws/odds")
public class OddsSocket {

    @Inject
    private OddsBroadcaster broadcaster;

    @OnOpen
    public void open(Session session) {
        broadcaster.add(session);
    }

    @OnMessage
    public void message(String text, Session session) {
        broadcaster.subscribe(session, text);
    }

    /** Nothing binary is ever expected. */
    @OnMessage
    public void binary(byte[] data, Session session) {
        broadcaster.refuse(session, "Text only");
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
