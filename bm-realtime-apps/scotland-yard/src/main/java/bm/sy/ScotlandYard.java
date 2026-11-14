/*
 * (C) Copyright 2026 Kristof Beiglböck
 *               kbeigl.github.io/bm
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package bm.sy;

import bm.sy.init.GameProps;
import bm.sy.init.GameRegistry;
import bm.sy.init.GameSetup;
import bm.sy.player.Detectives;
import bm.sy.player.MisterX;
import bm.sy.player.Player;
import bm.sy.player.ScotlandYardPlayer;
import bm.traccar.api.Api;
import bm.traccar.api.Api.Users;
import bm.traccar.api.Api.Users.TraccarRole;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Position;
import bm.traccar.generated.model.dto.User;
import bm.traccar.rt.RealTimeController;
import bm.traccar.scenario.Scenario;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Scotland Yard as a Traccar realtime scenario */
public class ScotlandYard extends Scenario {

  private static final Logger logger = LoggerFactory.getLogger(ScotlandYard.class);

  // realtime properties - read only, logged at startup
  public static final String PROP_HOST = "traccar.host";
  public static final String PROP_USER = "traccar.name";
  public static final String PROP_EMAIL = "traccar.email";
  public static final String PROP_PASSWORD = "traccar.password";

  // scotland yard properties
  public static final String PROP_DETECTIVES = "scotland-yard.nrOfDetectives";
  public static final String PROP_ROUNDS = "scotland-yard.nrOfRounds";
  public static final String PROP_ROUND_MILLIS = "scotland-yard.roundMillis";

  public static final int DEFAULT_DETECTIVES = 2;
  public static final int DEFAULT_ROUNDS = 22;
  public static final long DEFAULT_ROUND_MILLIS = 100;

  /** Maximum time to wait for the controller to receive the position update of a move. */
  public static final long MOVE_TIMEOUT_MS = 10_000L;

  /** Poll interval while waiting for a position update. */
  private static final long POLL_MILLIS = 100L;

  public static final String PREFIX = GameSetup.PREFIX;
  public static final String MISTER_X = GameSetup.MISTER_X;
  public static final String DETECTIVES = GameSetup.DETECTIVES;
  public static final String MANAGER = GameSetup.MANAGER;

  private final GameProps gameProps;
  private final Properties properties;
  private final int nrOfDetectives;
  private final int nrOfRounds;
  private final long roundMillis;

  private GameSetup gameSetup;
  private GameRegistry gameRegistry;
  private final List<Player> players = new ArrayList<>();

  // the user hosting the game (?)
  private User traccarAccount;
  private TraccarRole hostRole;

  private Api api;
  private Users userApi;
  private RealTimeController controller;

  /** Scenario with the settings of {@code application.properties} on the classpath. */
  public ScotlandYard() {
    this(new Properties());
  }

  /**
   * Scenario with explicit settings. Missing keys fall back to {@code application.properties} on
   * the classpath and finally to the defaults.
   */
  public ScotlandYard(Properties settings) {
    this.gameProps = new GameProps(settings);
    this.properties = gameProps.getProperties();
    this.nrOfDetectives = gameProps.intProperty(PROP_DETECTIVES, DEFAULT_DETECTIVES);
    this.nrOfRounds = gameProps.intProperty(PROP_ROUNDS, DEFAULT_ROUNDS);
    this.roundMillis = gameProps.longProperty(PROP_ROUND_MILLIS, DEFAULT_ROUND_MILLIS);
    if (nrOfDetectives < 1) {
      throw new IllegalArgumentException(PROP_DETECTIVES + " must be >= 1: " + nrOfDetectives);
    }
    if (nrOfRounds < 1) {
      throw new IllegalArgumentException(PROP_ROUNDS + " must be >= 1: " + nrOfRounds);
    }
    if (roundMillis < 0) {
      throw new IllegalArgumentException(PROP_ROUND_MILLIS + " must be >= 0: " + roundMillis);
    }
  }

  @Override
  public String getName() {
    return "Scotland Yard Game";
  }

  @Override
  public void initScenario() throws Exception {
    // gameProps.logProperties(logger, traccarAccount, hostRole, nrOfDetectives, nrOfRounds,
    // roundMillis);

    initRealtimeInstance();

    // TODO: check if game is already setup / running

    // setup for all users ..
    gameSetup = new GameSetup(realtimeContext, nrOfDetectives);
    // after setup @send credentials to gamers

    switch (hostRole) {
      case VIRTUAL_ADMIN -> // fail fast
          logger.warn(
              "host {} is a virtual admin - not recommended for production",
              traccarAccount.getName());
      case ADMIN -> {
        gameSetup.initGameAsAdmin();
        initManagerRuntime(); // set manager and open registry
      }
      case MANAGER -> {
        gameSetup.initGameAsManager();
        initManagerRuntime(); // set manager and open registry
      }
      // init ends here, regular users skip init
      case REG_USER -> gameSetup.welcomePlayerInRole();
    }
  }

  // kinda confusing
  private void initManagerRuntime() throws Exception {
    if (hostRole == TraccarRole.ADMIN) { // else already MANAGER (?)
      User gameManager = getGameManager();
      logger.info("GameManager: {} ({})", gameManager.getName(), gameManager.getEmail());
      controller.switchAndInitialize(gameManager);
    }

    // host opens registry and waits for pawns to send initial signals
    gameRegistry =
        new GameRegistry(
            realtimeContext, // use gamesetup reference?
            gameSetup.getGameBoard(),
            gameSetup.getMisterXpawn(),
            gameSetup.getDetectivePawns());
    gameRegistry.openRegistry();
    // waiting for players to send their start station ..
  }

  // questionable method
  private void initRealtimeInstance() {
    // login has succeeded at this point -set realtime ...
    traccarAccount = realtimeContext.getRealtimeUser();
    if (traccarAccount == null) {
      throw new IllegalStateException("no user is logged in to the realtime service");
    }
    // convenience access
    api = realtimeContext.getApi();
    userApi = api.getUsersApi();
    hostRole = userApi.getTraccarRole(traccarAccount);
    controller = realtimeContext.getRealTimeController();
  }

  /**
   * Wait until all registered pawns have sent their initial start station / life sign, then close
   * the registry for game time.
   */
  public void awaitRegistrations() throws InterruptedException {
    if (gameRegistry != null && gameRegistry.isOpen() && !gameRegistry.isClosed()) {
      try {
        gameRegistry.awaitRegistrations();
        System.out.println("\n\tPlayers and Trackers registered ... Let the game begin ..\n");
      } catch (IllegalStateException e) {
        System.out.println("\n\tRegistration time is up ... game shutting down .. GAME OVER\n");
      } finally {
        gameRegistry.closeRegistry();
      }
    }
  }

  @Override
  public void runScenario() throws Exception {
    switch (hostRole) {
      case VIRTUAL_ADMIN -> // fail fast
          logger.warn(
              "host {} is a virtual admin and can not participate", traccarAccount.getName());
      case ADMIN, MANAGER -> {
        // an admin host switched to the game manager session in initScenario() - demo mode
        logger.info("host {} is the game manager - starting game ...", traccarAccount.getName());
        // the manager holds all trackers: let the random players play against each other
        // in the move order of the game: detectives first, then Mister X
        players.clear();
        players.add(createDetectives());
        players.add(createMisterX());
        playRounds();
      }
      case REG_USER -> {
        logger.info("host {} is a regular user ...", traccarAccount.getName());
        players.clear();
        players.add(createPlayerInRole());
        playRounds();
      }
    }
  }

  /**
   * The actual game flow for the local {@link #getPlayers() players}: set up trackers, register,
   * wait for all registrations (manager only), then play the rounds event driven.
   *
   * <p>There is no round timer. The players move in the order of the {@link #getPlayers() players}
   * list; after a move the game waits until the {@link RealTimeController} has received the new
   * positions of the moved pawns - that is the event for the next player to move. The game ends
   * after {@link #getNrOfRounds() nrOfRounds}.
   */
  private void playRounds() throws InterruptedException {
    for (Player player : players) {
      player.setupTrackers();
      player.register();
    }
    awaitRegistrations(); // no-op for regular users (no registry)
    logger.info("Starting {} with {} rounds ...", getName(), nrOfRounds);

    for (int round = 1; round <= nrOfRounds; round++) {
      logger.info("round {} / {}", round, nrOfRounds);
      for (Player player : players) {
        // remember the last known positions before the move
        Map<String, Position> before = new HashMap<>();
        for (Device pawn : player.getPawns())
          controller
              .getLatestPositionForDevice(pawn.getUniqueId())
              .ifPresent(pos -> before.put(pawn.getUniqueId(), pos));

        player.makeYourMove(round);

        // the next player waits until the controller has received the moves
        for (Device pawn : player.getPawns()) {
          Position moved =
              awaitPositionUpdate(pawn, before.get(pawn.getUniqueId()), MOVE_TIMEOUT_MS);
          if (moved == null) {
            throw new IllegalStateException(
                "round " + round + ": no position update for " + pawn.getName());
          }
          logger.info("round {}: {} arrived at {}", round, pawn.getName(), moved.getFixTime());
        }
      }
    }
    logger.info("{} completed after {} rounds", getName(), nrOfRounds);
  }

  /**
   * Wait for the controller to receive a position update of a pawn, i.e. a position that differs
   * from the one known before the move. Returns {@code null} on timeout.
   */
  private Position awaitPositionUpdate(Device pawn, Position before, long timeoutMs)
      throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMs;
    long remaining;
    while ((remaining = deadline - System.currentTimeMillis()) > 0) {
      Position pos = controller.awaitPositionForDevice(pawn.getUniqueId(), remaining);
      if (pos == null) return null;
      if (before == null || !Objects.equals(pos.getId(), before.getId())) return pos;
      Thread.sleep(POLL_MILLIS);
    }
    return null;
  }

  // ---------------------------------------------------------------- players

  /** Mister X with the pawn created by the setup, observing the detective pawns. */
  public MisterX createMisterX() {
    requireSetup();
    return new MisterX(
        realtimeContext, gameSetup.getGameBoard(), getMisterXpawn(), getDetectivePawns());
  }

  /** The detectives with the pawns created by the setup, observing Mister X. */
  public Detectives createDetectives() {
    requireSetup();
    return new Detectives(
        realtimeContext, gameSetup.getGameBoard(), getDetectivePawns(), getMisterXpawn());
  }

  /** The player for the game role of a regular user, based on his assigned pawns. */
  public ScotlandYardPlayer createPlayerInRole() {
    requireSetup();
    String role = gameSetup.getPlayerRole().orElseThrow(() -> new IllegalStateException("no role"));
    List<Device> mine = gameSetup.getMyPawns();
    if ("Mister X".equalsIgnoreCase(role)) {
      // a regular user does not see the opponent pawns
      return new MisterX(realtimeContext, gameSetup.getGameBoard(), mine.get(0), List.of());
    }
    if ("Detectives".equalsIgnoreCase(role)) {
      return new Detectives(realtimeContext, gameSetup.getGameBoard(), mine, null);
    }
    throw new IllegalStateException("unknown player role " + role);
  }

  private void requireSetup() {
    if (gameSetup == null) {
      throw new IllegalStateException("game is not initialized, call initScenario() first");
    }
  }

  /** The players driven by this host (both for the manager, one for a regular user). */
  public List<Player> getPlayers() {
    return Collections.unmodifiableList(players);
  }

  @Override
  public void shutdownScenario() throws Exception {
    logger.info("Cleaning up {} ...", getName());
    restoreHostSession();
    if (gameSetup != null) gameSetup.cleanup(); // distinct method
    logger.info("{} cleanup complete", getName());
  }

  /**
   * If {@link #initScenario()} switched the realtime session to the game manager, switch back to
   * the original host. Cleanup must run with the host's permissions: the game manager cannot delete
   * itself, and a stale (deleted) session would break subsequent scenarios in the same context.
   */
  private void restoreHostSession() throws Exception {
    if (controller == null || traccarAccount == null) {
      return;
    }
    boolean sessionSwitched =
        controller
            .getControllerUser()
            .map(current -> !current.getId().equals(traccarAccount.getId()))
            .orElse(true);
    if (sessionSwitched) {
      logger.info("restoring realtime session of host {}", traccarAccount.getEmail());
      controller.switchAndInitialize(traccarAccount);
    }
  }

  // -------------------------------------------------------------- accessors

  /**
   * The devices owned by a player, read while authenticated as the player. Traccar's {@code GET
   * /devices} only returns the devices of the authenticated user (even for admins).
   */
  public List<Device> getPawnsOf(User player) {
    if (gameSetup != null) {
      return gameSetup.getPawnsOf(player);
    }
    List<Device> pawns = new ArrayList<>();
    try {
      api.runAs(player, () -> pawns.addAll(realtimeContext.getApi().getDevicesApi().getDevices()));
    } catch (Exception e) {
      throw new IllegalStateException("cannot read pawns of " + player.getName(), e);
    }
    return pawns;
  }

  public int getNrOfDetectives() {
    return nrOfDetectives;
  }

  public int getNrOfRounds() {
    return nrOfRounds;
  }

  public long getRoundMillis() {
    return roundMillis;
  }

  public Properties getProperties() {
    return properties;
  }

  public Optional<TraccarRole> getHostRole() {
    return Optional.ofNullable(hostRole);
  }

  public Optional<GameSetup> getGameSetup() {
    return Optional.ofNullable(gameSetup);
  }

  /**
   * Alias for {@link #getGameSetup()}. public Optional<GameSetup> getGameInit() { return
   * getGameSetup(); }
   */
  public Optional<GameRegistry> getGameRegistry() {
    return Optional.ofNullable(gameRegistry);
  }

  public Optional<String> getPlayerRole() {
    return gameSetup != null ? gameSetup.getPlayerRole() : Optional.empty();
  }

  public List<Device> getMyPawns() {
    return gameSetup != null ? gameSetup.getMyPawns() : Collections.emptyList();
  }

  public User getGameManager() {
    return gameSetup != null ? gameSetup.getGameManager() : null;
  }

  public User getMisterX() {
    return gameSetup != null ? gameSetup.getMisterX() : null;
  }

  public User getDetectives() {
    return gameSetup != null ? gameSetup.getDetectives() : null;
  }

  public Device getMisterXpawn() {
    return gameSetup != null ? gameSetup.getMisterXpawn() : null;
  }

  public List<Device> getDetectivePawns() {
    return gameSetup != null ? gameSetup.getDetectivePawns() : Collections.emptyList();
  }

  public List<User> getCreatedUsers() {
    return gameSetup != null ? gameSetup.getCreatedUsers() : Collections.emptyList();
  }

  public List<Device> getCreatedDevices() {
    return gameSetup != null ? gameSetup.getCreatedDevices() : Collections.emptyList();
  }

  public GameProps getGameProps() {
    return gameProps;
  }

  // ------------------------------------------------------------ properties

  /** Load {@code application.properties} from the classpath, empty if not present. */
  static Properties loadProperties() {
    return GameProps.loadProperties();
  }

  static String mask(String secret) {
    return GameProps.mask(secret);
  }
}
