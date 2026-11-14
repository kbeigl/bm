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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import bm.gps.tracker.TrackerOsmAnd;
import bm.sy.gameset.GameBoard;
import bm.sy.gameset.Station;
import bm.sy.init.GameRegistry;
import bm.sy.player.Detectives;
import bm.sy.player.MisterX;
import bm.sy.player.Move;
import bm.sy.player.Player;
import bm.sy.player.ScotlandYardPlayer;
import bm.traccar.api.Api.Users.TraccarRole;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Position;
import bm.traccar.rt.RealTimeController;
import bm.traccar.scenario.BaseScenarioTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Integration test for the {@link ScotlandYard} scenario against a running Traccar server.
 *
 * <p>The scenario is executed phase by phase, so the game setup can be verified after {@code init}
 * and the cleanup after {@code shutdown}.
 */
public class ScotlandYardPlayIT extends BaseScenarioTest {
  protected static final Logger logger = LoggerFactory.getLogger(ScotlandYardPlayIT.class);

  /**
   * Full cycle of the {@link ScotlandYard} scenario in its three explicit phases: {@code
   * initScenario}, {@code runScenario} and {@code shutdownScenario}.
   *
   * <p>The event driven game play of {@link #round2eventScenario()} is now implemented in {@code
   * ScotlandYard.playRounds()}: the test host (switched to the game manager in init) drives both
   * random players in move order and every position update observed by the controller is the event
   * for the next player to move.
   */
  @Test
  void syEventScenario() throws Exception {
    logger.info("current API user is {}", api.getBasicAuth().getUsername());
    Properties props = new Properties();
    props.setProperty(ScotlandYard.PROP_ROUNDS, "5");
    ScotlandYard game = new ScotlandYard(props);

    // init: setup users, pawns, open registry (host becomes game manager)
    initScenario(game);
    GameRegistry registry = game.getGameRegistry().orElseThrow();
    assertTrue(registry.isOpen(), "registry open after init");

    // run: setup trackers, register, await registrations, play the rounds
    runScenario(game);
    assertTrue(registry.isClosed(), "registry closed after registrations");
    assertTrue(registry.allRegistered(), "all pawns registered: " + registry.missingPawns());
    assertEquals(2, game.getPlayers().size(), "detectives and Mister X");
    GameBoard gameBoard = game.getGameSetup().orElseThrow().getGameBoard();
    for (Player player : game.getPlayers()) {
      ScotlandYardPlayer syPlayer = (ScotlandYardPlayer) player;
      assertEquals(game.getNrOfRounds(), syPlayer.getRound(), "played all rounds");
      for (Move move : syPlayer.getHistory())
        if (!move.isPlacement())
          assertTrue(gameBoard.canMove(move.from(), move.to(), move.modality()), "legal: " + move);
    }
    // the manager sees the last positions of all pawns
    for (Device pawn : game.getCreatedDevices())
      assertTrue(
          realTimeContext
              .getRealTimeController()
              .getLatestPositionForDevice(pawn.getUniqueId())
              .isPresent(),
          "position of " + pawn.getUniqueId());

    // shutdown: cleanup users and pawns
    shutdownScenario(game);
    assertTrue(game.getCreatedUsers().isEmpty(), "users cleaned up");
    assertTrue(game.getCreatedDevices().isEmpty(), "pawns cleaned up");
  }

  @Test
  void round2eventScenario() throws Exception { // case MANAGER

    logger.info("current API user is {}", api.getBasicAuth().getUsername());
    Properties props = new Properties();
    props.setProperty(ScotlandYard.PROP_ROUND_MILLIS, "1000");
    props.setProperty(ScotlandYard.PROP_ROUNDS, "5");
    ScotlandYard game = new ScotlandYard(props);
    initScenario(game);

    // case MANAGER -> drives both players (holds all trackers) =====
    MisterX misterX = game.createMisterX();
    Detectives detectives = game.createDetectives();
    List<ScotlandYardPlayer> players = List.of(detectives, misterX);

    for (ScotlandYardPlayer player : players) {
      player.setupTrackers();
      player.register();
    }
    game.awaitRegistrations();

    // event driven play: no round timer, the position update of a pawn
    // observed by the controller is the event for the next player to move
    RealTimeController controller = realTimeContext.getRealTimeController();
    int nrOfRounds = game.getNrOfRounds();
    for (int round = 1; round <= nrOfRounds; round++) {
      logger.info("round {} / {}", round, nrOfRounds);
      // move order of the pawns: detectives first, then Mister X
      for (ScotlandYardPlayer player : players) {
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
              awaitPositionUpdate(
                  controller, pawn, before.get(pawn.getUniqueId()), ScotlandYard.MOVE_TIMEOUT_MS);
          assertNotNull(moved, "round " + round + ": no position update for " + pawn.getName());
          logger.info("round {}: {} arrived at {}", round, pawn.getName(), moved.getFixTime());
        }
      }
    }
    logger.info("{} completed after {} rounds", game.getName(), nrOfRounds);

    shutdownScenario(game);
  }

  /**
   * Wait for the controller to receive a position update of a pawn, i.e. a position that differs
   * from the one known before the move. Returns {@code null} on timeout.
   */
  private Position awaitPositionUpdate(
      RealTimeController controller, Device pawn, Position before, long timeoutMs)
      throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMs;
    long remaining;
    while ((remaining = deadline - System.currentTimeMillis()) > 0) {
      Position pos = controller.awaitPositionForDevice(pawn.getUniqueId(), remaining);
      if (pos == null) return null;
      if (before == null || !Objects.equals(pos.getId(), before.getId())) return pos;
      Thread.sleep(100L);
    }
    return null;
  }

  /**
   * Preimplementation of {@link ScotlandYard#runScenario()} with the players.
   *
   * <p>The test host is the game manager and holds all trackers, so it drives both random players:
   * {@link MisterX} and {@link Detectives}. The transition from initScenario() to runScenario() is
   * made explicit: setup trackers, register, await registrations, then play the rounds.
   */
  @Test
  void init2runScenario() throws Exception { // case MANAGER

    // common block for all instances of the game, regardless of role
    logger.info("current API user is {}", api.getBasicAuth().getUsername());
    Properties props = new Properties();
    // map rendering works fine with one second refresh rate (test fastest..)
    props.setProperty(ScotlandYard.PROP_ROUND_MILLIS, "1000");
    props.setProperty(ScotlandYard.PROP_ROUNDS, "5");
    ScotlandYard game = new ScotlandYard(props);
    initScenario(game);

    GameBoard gameBoard = game.getGameSetup().orElseThrow().getGameBoard();
    GameRegistry registry = game.getGameRegistry().orElseThrow();
    assertTrue(registry.isOpen(), "registry open after init");

    // case MANAGER -> drives both players (holds all trackers) =====
    // traccar manager > game manager
    // logger.info("current GameManager is {} ", game.getGameManager().getName());
    // logger.info("current TraccarRole is {} ",
    // api.getUsersApi().getTraccarRole(game.getGameManager()));
    assertEquals(
        TraccarRole.MANAGER,
        api.getUsersApi().getTraccarRole(game.getGameManager()),
        "game manager has MANAGER role");

    // beta: full game with MANAGER account - will be Demo Mode
    MisterX misterX = game.createMisterX();
    Detectives detectives = game.createDetectives();
    List<ScotlandYardPlayer> players = List.of(detectives, misterX);

    for (ScotlandYardPlayer player : players) {
      player.setupTrackers();
      player.register();
    }
    // detectives are placed on distinct start stations, Mister X stays hidden
    assertEquals(game.getNrOfDetectives(), detectives.getOccupiedStations().size());
    for (Station start : detectives.getOccupiedStations())
      assertTrue(start.start(), start + " is a start station");
    assertNull(misterX.getMrXstart(), "Mister X chooses his start with the first move");
    assertNull(misterX.stationOf(misterX.getPawn()), "Mister X not on the board yet");

    // runScenario / play ---------------------------------
    game.awaitRegistrations();
    assertTrue(registry.isClosed(), "registry closed after registrations");
    assertTrue(registry.allRegistered(), "all pawns registered: " + registry.missingPawns());
    assertEquals(
        detectives.getOccupiedStations(),
        Set.copyOf(registry.getDetectiveStartStations().values()));

    // beta: still using fixed rounds > geoFence detection for dynamic round count
    int nrOfRounds = game.getNrOfRounds();
    logger.info("Starting {} with {} rounds ...", game.getName(), nrOfRounds);
    for (int round = 1; round <= nrOfRounds; round++) {
      logger.info("round {} / {}", round, nrOfRounds);
      // detectives first, then Mister X
      for (ScotlandYardPlayer player : players) player.makeYourMove(round);
      Thread.sleep(game.getRoundMillis());
    }
    logger.info("{} completed after {} rounds", game.getName(), nrOfRounds);

    // every move in the history is legal on the board
    for (ScotlandYardPlayer player : players) {
      for (Move move : player.getHistory()) {
        if (!move.isPlacement())
          assertTrue(gameBoard.canMove(move.from(), move.to(), move.modality()), "legal: " + move);
      }
    }
    assertEquals(nrOfRounds, misterX.getHistory().size(), "one move per round");
    Move entry = misterX.getHistory().get(0);
    assertTrue(entry.isPlacement(), "round 1: Mister X enters the board");
    assertEquals(1, entry.round());
    assertEquals(misterX.getMrXstart(), entry.to());
    // the manager sees the last positions of all pawns
    for (Device pawn : game.getCreatedDevices())
      assertTrue(
          realTimeContext
              .getRealTimeController()
              .getLatestPositionForDevice(pawn.getUniqueId())
              .isPresent(),
          "position of " + pawn.getUniqueId());

    shutdownScenario(game);
  }

  @Test
  void scribble4runScenario() throws Exception {

    logger.info("current API user is {}", api.getBasicAuth().getUsername());
    Properties props = new Properties();
    // map rendering works fine with one second refresh rate (test fastest..)
    props.setProperty(ScotlandYard.PROP_ROUND_MILLIS, "1000");
    props.setProperty(ScotlandYard.PROP_ROUNDS, "5");
    ScotlandYard game = new ScotlandYard(props);
    initScenario(game); // ------------------------------------------

    // List<Device> devices = game.getCreatedDevices();
    GameBoard gameBoard = game.getGameSetup().orElseThrow().getGameBoard();
    // List<Station> startStations = gameBoard.getStartStations();
    Station[] gameStations = new Station[gameBoard.maxStation() + 1];
    for (Station station : gameBoard.getStations()) gameStations[station.number()] = station;

    // case REG_USER -> MANAGER ===========================

    // case REG_USER -> SY_ROLE = MISTER_X ================
    // device shows result -> no user required!
    Device mrX = game.getMisterXpawn();
    // tracker makes actual move
    TrackerOsmAnd mrXtracker = realTimeContext.getService().getTracker(mrX.getUniqueId());

    // initially use tracker with geo coordinates
    // York bridge, regents park inner circle, London
    // change to game.getMisterX().LIFE_SIGN_LAT (visibility)
    // or even create Station with that lat/lon
    mrXtracker.getTrackerStatus().setLatitude(51.527660d);
    mrXtracker.getTrackerStatus().setLongitude(-0.153690d);
    mrXtracker.sendTrackerStatus();

    // case REG_USER -> SY_ROLE = DETECTIVES ==============
    List<Device> detectives = game.getDetectivePawns();
    TrackerOsmAnd[] detectiveTracker = new TrackerOsmAnd[detectives.size()];

    for (int i = 0; i < detectives.size(); i++) {
      TrackerOsmAnd tracker =
          realTimeContext.getService().getTracker(detectives.get(i).getUniqueId());
      assertNotNull(tracker, "tracker for " + detectives.get(i).getUniqueId());
      detectiveTracker[i] = tracker;
    }

    // detectiveTracker[i].moveTo(station)
    for (int i = 0; i < detectives.size(); i++)
      moveTo(detectiveTracker[i], gameBoard.getStartStations().get(i));
    // random
    // moveTo(mrXtracker, gameBoard.getStartStations().get(55));

    // runScenario / play ---------------------------------
    game.awaitRegistrations();
    int nrOfRounds = game.getNrOfRounds();
    logger.info("Starting {} with {} rounds ...", game.getName(), game.getNrOfRounds());
    for (int round = 1; round <= nrOfRounds; round++) {
      logger.info("round {} / {}", round, nrOfRounds);

      // detectives first
      for (int det = 0; det < detectives.size(); det++)
        moveTo(detectiveTracker[det], gameStations[round + det]);

      // then Mister X
      moveTo(mrXtracker, gameStations[round + 30]);

      Thread.sleep(game.getRoundMillis());
    }
    logger.info("{} completed after {} rounds", game.getName(), nrOfRounds);

    // skipping runScenario -------------------------------
    shutdownScenario(game);
  }

  // to be re/moved
  private void moveTo(TrackerOsmAnd tracker, Station station) {
    tracker.getTrackerStatus().setLatitude(station.lat());
    tracker.getTrackerStatus().setLongitude(station.lon());
    tracker.sendTrackerStatus();
  }
}
