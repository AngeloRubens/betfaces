package it.betfaces.web;

import java.util.Arrays;

import jakarta.inject.Inject;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.PathParam;
import jakarta.websocket.server.ServerEndpoint;

import it.betfaces.feed.Sport;

/**
 * Public odds push, one channel per sport, so that a page receives only what it shows or has bet on.
 * The connection carries no node-specific identifier and needs no prior page from
 * this node: any node can accept it, which is why {@code o:socket} is not used here. The data is the
 * same for everybody and messages from clients are never read (most runtimes close the connection, Quarkus ignores
 * small ones), so there is nothing to authorise.
 */
@ServerEndpoint("/ws/odds/{sport}")
public class OddsSocket {

    @Inject
    private OddsBroadcaster broadcaster;

    @OnOpen
    public void open(Session session, @PathParam("sport") String sport) {
        Arrays.stream(Sport.values()).filter(known -> known.key().equals(sport)).findFirst().ifPresentOrElse(
                known -> broadcaster.add(session, known),
                () -> OddsBroadcaster.close(session, "No such channel"));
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
