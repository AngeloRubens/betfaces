package it.betfaces.infrastructure.store;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.domain.betting.Leg;

/**
 * Node-local adapter: bets and balances are not shared with other nodes and are lost on restart.
 * Accounts idle for longer than the time to live are dropped to keep memory bounded.
 */
public final class InMemoryBetStore implements BetStore {

    public static final long INITIAL_BALANCE = 1_000;
    public static final int MAX_OPEN = 20;
    public static final int MAX_HISTORY = 50;

    private static final class Account {
        long balance = INITIAL_BALANCE;
        final Map<String, Bet> bets = new LinkedHashMap<>();
        final Set<String> claims = new HashSet<>();
        boolean won;
        boolean wonAccumulator;
        Instant touched;
    }

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;
    private final int maxAccounts;

    public InMemoryBetStore(Clock clock, Duration ttl, int maxAccounts) {
        this.clock = clock;
        this.ttl = ttl;
        this.maxAccounts = maxAccounts;
    }

    @Override
    public long balance(String user) {
        AtomicReference<Long> result = new AtomicReference<>(INITIAL_BALANCE);
        accounts.computeIfPresent(user, (key, account) -> {
            account.touched = clock.instant();
            result.set(account.balance);
            return account;
        });
        return result.get();
    }

    @Override
    public Placement place(String user, Bet bet) {
        if (accounts.containsKey(user)) {
            return placeUnchecked(user, bet);
        }
        synchronized (this) {
            return placeNew(user, bet);
        }
    }

    private Placement placeNew(String user, Bet bet) {
        return room(user) ? placeUnchecked(user, bet) : Placement.STORE_FULL;
    }

    private Placement placeUnchecked(String user, Bet bet) {
        AtomicReference<Placement> result = new AtomicReference<>();
        accounts.compute(user, (key, existing) -> {
            Account account = existing == null ? new Account() : existing;
            account.touched = clock.instant();
            result.set(place(account, bet));
            return account;
        });
        return result.get();
    }

    private static Placement place(Account account, Bet bet) {
        if (account.bets.containsKey(bet.key())) {
            return Placement.DUPLICATE;
        }
        if (bet.stake() <= 0 || bet.stake() > account.balance) {
            return Placement.INSUFFICIENT_FUNDS;
        }
        if (account.bets.values().stream().filter(InMemoryBetStore::isOpen).count() >= MAX_OPEN) {
            return Placement.TOO_MANY_OPEN;
        }
        account.balance -= bet.stake();
        account.bets.put(bet.key(), bet);
        trim(account);
        return Placement.PLACED;
    }

    private static boolean isOpen(Bet bet) {
        return bet.status() == Bet.Status.PENDING || bet.status() == Bet.Status.ACCEPTED;
    }

    /** Forgets the oldest closed bets; open ones are never dropped. */
    private static void trim(Account account) {
        var iterator = account.bets.values().iterator();
        while (account.bets.size() > MAX_HISTORY && iterator.hasNext()) {
            if (!isOpen(iterator.next())) {
                iterator.remove();
            }
        }
    }

    @Override
    public Grant grant(String user, String claim, long amount) {
        if (accounts.containsKey(user)) {
            return grantUnchecked(user, claim, amount);
        }
        synchronized (this) {
            return room(user) ? grantUnchecked(user, claim, amount) : Grant.STORE_FULL;
        }
    }

    private Grant grantUnchecked(String user, String claim, long amount) {
        AtomicReference<Grant> result = new AtomicReference<>(Grant.ALREADY);
        accounts.compute(user, (key, existing) -> {
            Account account = existing == null ? new Account() : existing;
            account.touched = clock.instant();
            String group = claim.substring(0, claim.indexOf(':') + 1);
            boolean claimed = account.claims.contains(claim) || !group.isEmpty() && account.claims.stream()
                    .anyMatch(old -> old.startsWith(group) && old.compareTo(claim) > 0);
            if (!claimed) {
                if (!group.isEmpty()) {
                    account.claims.removeIf(old -> old.startsWith(group));
                }
                account.claims.add(claim);
                account.balance += amount;
                result.set(Grant.GRANTED);
            }
            return account;
        });
        return result.get();
    }

    @Override
    public boolean hasWon(String user, boolean accumulator) {
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        accounts.computeIfPresent(user, (key, account) -> {
            result.set(accumulator ? account.wonAccumulator : account.won);
            return account;
        });
        return result.get();
    }

    @Override
    public Set<String> claims(String user) {
        Set<String> result = new HashSet<>();
        accounts.computeIfPresent(user, (key, account) -> {
            account.touched = clock.instant();
            result.addAll(account.claims);
            return account;
        });
        return result;
    }

    /** Whether the user has an account or may open one. Called holding the lock of the store. */
    private boolean room(String user) {
        if (!accounts.containsKey(user) && accounts.size() >= maxAccounts) {
            evictIdle();
        }
        return accounts.containsKey(user) || accounts.size() < maxAccounts;
    }

    @Override
    public boolean transition(String user, String key, Bet.Status expected, Bet.Status next, long credit) {
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        accounts.computeIfPresent(user, (id, account) -> {
            Bet bet = account.bets.get(key);
            if (bet != null && bet.status() == expected) {
                account.bets.put(key, bet.withStatus(next));
                account.balance += credit;
                if (next == Bet.Status.WON) {
                    account.won = true;
                    account.wonAccumulator |= bet.legs().size() > 1;
                }
                result.set(true);
            }
            return account;
        });
        return result.get();
    }

    @Override
    public boolean accept(String user, String key, List<Leg> legs) {
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        accounts.computeIfPresent(user, (id, account) -> {
            Bet bet = account.bets.get(key);
            if (bet != null && bet.status() == Bet.Status.PENDING) {
                account.bets.put(key, bet.acceptedWith(legs));
                result.set(true);
            }
            return account;
        });
        return result.get();
    }

    @Override
    public List<Bet> bets(String user) {
        List<Bet> result = new ArrayList<>();
        accounts.computeIfPresent(user, (key, account) -> {
            account.touched = clock.instant();
            result.addAll(account.bets.values());
            return account;
        });
        Collections.reverse(result);
        return result;
    }

    private void evictIdle() {
        Instant limit = clock.instant().minus(ttl);
        for (String user : accounts.keySet()) {
            accounts.computeIfPresent(user, (key, account) -> account.touched.isBefore(limit) ? null : account);
        }
    }
}
