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
package bm.sy.player;

import bm.gps.tracker.TrackerOsmAnd;
import bm.sy.gameset.GameBoard;
import bm.sy.gameset.Modality;
import bm.sy.gameset.Station;
import bm.sy.init.GameRegistry;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Position;
import bm.traccar.rt.RealTimeController;
import bm.traccar.rtapp.RealTimeContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common state and behaviour of a Scotland Yard player (Mister X or the detectives).
 *
 * <p>A player owns one or more pawns (Traccar devices), moves them with their {@link TrackerOsmAnd
 * trackers} and keeps track of the game:
 *
 * <ul>
 *   <li>the {@link GameBoard} to look up legal moves
 *   <li>the current {@link Station} of each own pawn and the complete {@link Move} history
 *   <li>the opponent pawns and their last positions observed via the {@link RealTimeController}
 *   <li>the current round
 * </ul>
 *
 * <p>Subclasses only decide <i>where</i> to go by implementing {@link #chooseMove(Device, List)}
 * and how to {@link #register()}. The default players are random players: they pick one of the
 * {@link #possibleMoves(Device) possible moves} at random.
 */
public abstract class ScotlandYardPlayer implements Player {

  protected final Logger logger = LoggerFactory.getLogger(getClass());

  /** Default tolerance in meters to match an observed position to a station. */
  public static final double DEFAULT_STATION_TOLERANCE_METERS =
      GameRegistry.DEFAULT_STATION_TOLERANCE_METERS;

  protected final RealTimeContext context;
  protected final RealTimeController controller;
  protected final GameBoard board;
  protected final Random random;

  /** The own pawns in a fixed order. */
  protected final List<Device> pawns;

  /** The opponent pawns, positions are observed via the realtime controller. */
  protected final List<Device> opponents;

  private final Map<String, TrackerOsmAnd> trackers = new LinkedHashMap<>();
  private final Map<String, Station> stations = new LinkedHashMap<>();
  private final Map<String, Station> opponentStations = new LinkedHashMap<>();
  private final List<Move> history = new ArrayList<>();
  private int round;

  /**
   * @param context realtime context providing trackers and live positions
   * @param board the shared game board
   * @param pawns the own pawns (devices), at least one
   * @param opponents the pawns of the other side, may be empty if unknown
   * @param random source of randomness for the default random strategy (seedable for tests)
   */
  protected ScotlandYardPlayer(
      RealTimeContext context,
      GameBoard board,
      List<Device> pawns,
      List<Device> opponents,
      Random random) {
    this.context = Objects.requireNonNull(context, "context");
    this.controller = context.getRealTimeController();
    this.board = Objects.requireNonNull(board, "board");
    this.pawns = List.copyOf(Objects.requireNonNull(pawns, "pawns"));
    this.opponents = List.copyOf(opponents == null ? List.of() : opponents);
    this.random = random == null ? new Random() : random;
    if (this.pawns.isEmpty()) {
      throw new IllegalArgumentException(getName() + " needs at least one pawn");
    }
  }

  // ------------------------------------------------------------- life cycle

  @Override
  public void setupTrackers() {
    for (Device pawn : pawns) {
      TrackerOsmAnd tracker = context.getService().getOrCreateTracker(pawn.getUniqueId());
      if (tracker == null) {
        throw new IllegalStateException("no tracker for pawn " + pawn.getUniqueId());
      }
      trackers.put(pawn.getUniqueId(), tracker);
    }
    logger.info("{} set up {} tracker(s)", getName(), trackers.size());
  }

  /**
   * Default round: observe the opponents, then move every own pawn to the station chosen by {@link
   * #chooseMove(Device, List)}. Pawns without a legal move stay where they are.
   */
  @Override
  public void makeYourMove(int round) {
    beginRound(round);
    moveAllPawns();
  }

  /** Enter a round: remember the round number and observe the opponents. */
  protected void beginRound(int round) {
    this.round = round;
    observeOpponents();
  }

  /** Move every own pawn to the station chosen by {@link #chooseMove(Device, List)}. */
  protected void moveAllPawns() {
    for (Device pawn : pawns) {
      List<Move> options = possibleMoves(pawn);
      if (options.isEmpty()) {
        logger.warn("{}: pawn {} is stuck at {}", getName(), pawn.getUniqueId(), stationOf(pawn));
        continue;
      }
      Move move = chooseMove(pawn, options);
      if (move == null) {
        logger.info("{}: pawn {} passes in round {}", getName(), pawn.getUniqueId(), round);
        continue;
      }
      moveTo(pawn, move.to(), move.modality());
    }
  }

  /**
   * Select one of the legal moves for a pawn. The default implementation is a random player.
   *
   * @param pawn the pawn to move
   * @param options the legal moves, never empty
   * @return the chosen move or {@code null} to pass
   */
  protected Move chooseMove(Device pawn, List<Move> options) {
    return options.get(random.nextInt(options.size()));
  }

  // ------------------------------------------------------------ board logic

  /**
   * All legal moves of a pawn from its current station: one per modality and adjacent station,
   * excluding stations occupied by own pawns.
   */
  public List<Move> possibleMoves(Device pawn) {
    Station from = stationOf(pawn);
    if (from == null) {
      return List.of();
    }
    List<Move> moves = new ArrayList<>();
    for (Modality modality : Modality.values()) {
      if (!isAllowed(modality)) continue;
      for (Station to : board.getNeighbors(from, modality)) {
        if (!isOccupiedByOwnPawn(to)) {
          moves.add(new Move(round + 1, pawn.getUniqueId(), from, to, modality));
        }
      }
    }
    return moves;
  }

  /** May this player use the modality? Only Mister X may take the ferry. */
  protected boolean isAllowed(Modality modality) {
    return modality != Modality.FERRY;
  }

  /** Is the station occupied by one of the own pawns? */
  public boolean isOccupiedByOwnPawn(Station station) {
    return stations.containsValue(station);
  }

  /** The stations occupied by the own pawns. */
  public Set<Station> getOccupiedStations() {
    return Set.copyOf(stations.values());
  }

  // ------------------------------------------------------------- observation

  /** Refresh the observed stations of the opponents from the latest live positions. */
  public void observeOpponents() {
    for (Device opponent : opponents) {
      observe(opponent).ifPresent(station -> opponentStations.put(opponent.getUniqueId(), station));
    }
  }

  /**
   * The station an opponent pawn is currently seen at, derived from its latest live position via
   * the realtime controller. Empty while the pawn is off the board or not visible to this user.
   */
  protected Optional<Station> observe(Device opponent) {
    return controller
        .getLatestPositionForDevice(opponent.getUniqueId())
        .flatMap(this::matchStation);
  }

  /** The last observed station of an opponent pawn, empty if never seen on the board. */
  public Optional<Station> getOpponentStation(Device opponent) {
    return Optional.ofNullable(opponentStations.get(opponent.getUniqueId()));
  }

  /** All last observed opponent stations by pawn uniqueId. */
  public Map<String, Station> getOpponentStations() {
    return Collections.unmodifiableMap(opponentStations);
  }

  /** Match a live position to the nearest station within the tolerance. */
  public Optional<Station> matchStation(Position position) {
    if (position == null || position.getLatitude() == null || position.getLongitude() == null) {
      return Optional.empty();
    }
    return nearestStation(
        position.getLatitude().doubleValue(), position.getLongitude().doubleValue());
  }

  /** The nearest station within {@value #DEFAULT_STATION_TOLERANCE_METERS} meters. */
  public Optional<Station> nearestStation(double lat, double lon) {
    Station nearest = null;
    double nearestMeters = Double.MAX_VALUE;
    for (Station station : board.getStations()) {
      double meters = GameRegistry.distanceMeters(lat, lon, station.lat(), station.lon());
      if (meters < nearestMeters) {
        nearestMeters = meters;
        nearest = station;
      }
    }
    return nearestMeters <= DEFAULT_STATION_TOLERANCE_METERS
        ? Optional.of(nearest)
        : Optional.empty();
  }

  // ---------------------------------------------------------------- moving

  /**
   * Place a pawn on a station without a link (start station or entering the board), record it as a
   * placement in the current round and send the position.
   */
  protected void placeAt(Device pawn, Station start) {
    stations.put(pawn.getUniqueId(), start);
    history.add(Move.placement(round, pawn.getUniqueId(), start));
    send(pawn, start.lat(), start.lon());
    logger.info("{}: {} placed at {}", getName(), pawn.getUniqueId(), start);
  }

  /** Move a pawn to an adjacent station, record the move and send the new position. */
  protected void moveTo(Device pawn, Station to, Modality modality) {
    Station from = stationOf(pawn);
    if (from != null && !board.canMove(from, to, modality)) {
      throw new IllegalArgumentException(
          "illegal move of " + pawn.getUniqueId() + ": " + from + " -" + modality + "-> " + to);
    }
    //  Move move = new Move(round, pawn.getUniqueId(), from, to, modality);
    Move move = new Move(round, pawn.getName(), from, to, modality);
    stations.put(pawn.getUniqueId(), to);
    history.add(move);
    send(pawn, to.lat(), to.lon());
    //  logger.info("{}: {}", getName(), move);
    logger.info("{}", move);
  }

  /** Send raw coordinates with the tracker of a pawn (e.g. a life sign off the board). */
  protected void send(Device pawn, double lat, double lon) {
    TrackerOsmAnd tracker = getTracker(pawn);
    tracker.getTrackerStatus().setLatitude(lat);
    tracker.getTrackerStatus().setLongitude(lon);
    tracker.sendTrackerStatus();
  }

  /** Pick a random element of a non-empty list. */
  protected <T> T pick(List<T> list) {
    return list.get(random.nextInt(list.size()));
  }

  // ------------------------------------------------------------- accessors

  public TrackerOsmAnd getTracker(Device pawn) {
    TrackerOsmAnd tracker = trackers.get(pawn.getUniqueId());
    if (tracker == null) {
      throw new IllegalStateException(
          "no tracker for " + pawn.getUniqueId() + " - call setupTrackers() first");
    }
    return tracker;
  }

  /** The current station of an own pawn, {@code null} before placement. */
  public Station stationOf(Device pawn) {
    return stations.get(pawn.getUniqueId());
  }

  @Override
  public List<Device> getPawns() {
    return pawns;
  }

  public List<Device> getOpponents() {
    return opponents;
  }

  public GameBoard getBoard() {
    return board;
  }

  public int getRound() {
    return round;
  }

  /** All placements and moves of this player in chronological order. */
  public List<Move> getHistory() {
    return Collections.unmodifiableList(history);
  }

  @Override
  public String toString() {
    return getName() + stations.values();
  }
}
