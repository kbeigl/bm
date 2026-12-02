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
import bm.traccar.api.Api;
import bm.traccar.api.Api.Users;
import bm.traccar.api.Api.Users.TraccarRole;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.User;
import bm.traccar.rt.RealTimeController;
import bm.traccar.scenario.Scenario;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

  /** Password of all users created by the scenario. */
  public static final String PLAYER_PASSWORD = GameSetup.PLAYER_PASSWORD;

  public static final String PREFIX = GameSetup.PREFIX;
  public static final String MISTER_X = GameSetup.MISTER_X;
  public static final String DETECTIVES = GameSetup.DETECTIVES;
  public static final String MANAGER = GameSetup.MANAGER;

  private final GameProps gameProps;
  private final Properties properties;
  private final int nrOfDetectives;
  private final int nrOfRounds;
  private final long roundMillis;

  // game setup and player management
  private GameSetup gameSetup;
  // registration of the pawns' players, initial stations ..
  private GameRegistry gameRegistry;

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

    initRealtimeInstance();
    // gameProps.logProperties(
    //    logger, traccarAccount, hostRole, nrOfDetectives, nrOfRounds, roundMillis);

    // TODO: check if game is already running

    // setup for all users ..
    gameSetup = new GameSetup(realtimeContext, nrOfDetectives);
    // after setup @send credentials to gamers

    switch (hostRole) {
      case VIRTUAL_ADMIN -> // fail fast
          logger.warn(
              "host {} is a virtual admin - not recommended for production",
              traccarAccount.getName());
      case ADMIN -> gameSetup.initGameAsAdmin();
      case MANAGER -> gameSetup.initGameAsManager();
      // case REG_USER -> gameSetup.playGameInRole();
      case REG_USER -> {
        logger.warn("Skipping game setup for regular user");
        return; // Exits at dev time
      }
    }

    // no we will focus on the game management and the players, not on the host's role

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

  private void initRealtimeInstance() {
    // login has succeeded at this point -set realtime ...
    traccarAccount = realtimeContext.getRealtimeUser();
    if (traccarAccount == null) {
      throw new IllegalStateException("no user is logged in to the realtime service");
    }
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

        // apply: controller.awaitPositionForDevice(null, timeoutMillis)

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
    awaitRegistrations();

    logger.info("Starting {} with {} rounds ...", getName(), nrOfRounds);

    // TODO: Start GPS players for all pawns (trackers are registered)
    // TODO: move the pawns along the GameBoard
    // TODO: Verify via RealTimeController
    // - the game manager sees all pawns
    // - Mister X only sees his pawn, the detectives only theirs

    for (int round = 1; round <= nrOfRounds; round++) {
      logger.debug("round {} of {}", round, nrOfRounds);
      Thread.sleep(roundMillis); // simulate game time
    }

    logger.info("{} completed after {} rounds", getName(), nrOfRounds);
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
