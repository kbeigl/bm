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
package bm.sy.init;

import bm.sy.gameset.GameBoard;
import bm.sy.gameset.Station;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Position;
import bm.traccar.rt.RealTimeController;
import bm.traccar.rtapp.RealTimeContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The registration desk of a Scotland Yard game.
 *
 * <p>After {@link GameSetup} has set up the players and their pawns, the registry is {@link
 * #openRegistry() opened} and waits for every registered pawn (device) to send its initial signal:
 *
 * <ul>
 *   <li><b>Mister X</b> only has to send a <i>life sign</i>: any position that shows he is ready,
 *       typically his hideout on the map but <b>not</b> on a station, so his start station remains
 *       secret. He enters the board with his first move.
 *   <li>Each <b>detective</b> pawn must send coordinates of a valid, free <b>start station</b>
 *       (within {@value #DEFAULT_STATION_TOLERANCE_METERS} meters by default). Two detectives
 *       cannot register on the same start station.
 * </ul>
 *
 * <p>Once all pawns have reported, the registry {@link #isClosed() closes} for game time and the
 * game flow can continue with the first round. Live positions are read from the {@link
 * RealTimeController}, which receives them via the Traccar WebSocket.
 */
public class GameRegistry {

  private static final Logger logger = LoggerFactory.getLogger(GameRegistry.class);

  /** Default tolerance in meters to match a reported position to a start station. */
  public static final double DEFAULT_STATION_TOLERANCE_METERS = 50d;

  /** Default poll interval while waiting for registrations. */
  public static final long DEFAULT_POLL_MILLIS = 500L;

  /** Default time the registry stays open before giving up. */
  public static final long DEFAULT_REGISTRY_TIMEOUT_MILLIS = 10 * 1000L;

  private final RealTimeController controller;
  private final GameBoard gameBoard;
  private final Device misterXpawn;
  private final List<Device> detectivePawns;
  private final double stationToleranceMeters;

  // registration state
  private boolean open;
  private boolean closed;
  private Position misterXlifeSign;
  private final Map<String, Station> detectiveStartStations = new LinkedHashMap<>();

  /**
   * Registry for the pawns created by {@link GameSetup} with the default station tolerance.
   *
   * @param context the realtime context of the running scenario (provides live positions)
   * @param gameBoard the board with the valid start stations and the bounding box
   * @param misterXpawn the pawn of Mister X
   * @param detectivePawns the pawns of the detectives, one per detective
   */
  public GameRegistry(
      RealTimeContext context,
      GameBoard gameBoard,
      Device misterXpawn,
      List<Device> detectivePawns) {
    this(context, gameBoard, misterXpawn, detectivePawns, DEFAULT_STATION_TOLERANCE_METERS);
  }

  /**
   * Registry with an explicit tolerance for matching detective positions to start stations.
   *
   * @param stationToleranceMeters maximum distance in meters between a reported position and a
   *     start station to accept the registration
   */
  public GameRegistry(
      RealTimeContext context,
      GameBoard gameBoard,
      Device misterXpawn,
      List<Device> detectivePawns,
      double stationToleranceMeters) {
    Objects.requireNonNull(context, "context");
    this.controller = Objects.requireNonNull(context.getRealTimeController(), "controller");
    this.gameBoard = Objects.requireNonNull(gameBoard, "gameBoard");
    this.misterXpawn = Objects.requireNonNull(misterXpawn, "misterXpawn");
    this.detectivePawns = List.copyOf(Objects.requireNonNull(detectivePawns, "detectivePawns"));
    if (this.detectivePawns.isEmpty()) {
      throw new IllegalArgumentException("at least one detective pawn is required");
    }
    if (stationToleranceMeters <= 0) {
      throw new IllegalArgumentException(
          "stationToleranceMeters must be > 0: " + stationToleranceMeters);
    }
    this.stationToleranceMeters = stationToleranceMeters;
  }

  // ------------------------------------------------------------- life cycle

  /** Open the registry: the pawns may now send their initial station / life sign. */
  public void openRegistry() {
    if (closed) {
      throw new IllegalStateException("registry is already closed for game time");
    }
    open = true;
    logger.info(
        "registry is open: waiting for {} and {} detective pawns on {} start stations ..",
        misterXpawn.getUniqueId(),
        detectivePawns.size(),
        gameBoard.getStartStations().size());
  }

  /**
   * Wait with the default timeout until all pawns have registered, then close the registry.
   *
   * @see #awaitRegistrations(long)
   */
  public void awaitRegistrations() throws InterruptedException {
    awaitRegistrations(DEFAULT_REGISTRY_TIMEOUT_MILLIS);
  }

  /**
   * Wait until Mister X has sent his life sign and every detective pawn has sent valid start
   * station coordinates, then close the registry for game time.
   *
   * @param timeoutMillis how long the registry stays open before giving up
   * @throws IllegalStateException if the registry was not opened or the timeout expires
   * @throws InterruptedException if the waiting thread is interrupted
   */
  public void awaitRegistrations(long timeoutMillis) throws InterruptedException {
    if (!open) {
      throw new IllegalStateException("registry is not open, call openRegistry() first");
    }
    long deadline = System.currentTimeMillis() + timeoutMillis;
    while (!allRegistered()) {
      pollRegistrations();
      if (allRegistered()) break;

      if (System.currentTimeMillis() >= deadline) {
        throw new IllegalStateException(
            "registry timed out after " + timeoutMillis + " ms, still missing: " + missingPawns());
      }
      Thread.sleep(DEFAULT_POLL_MILLIS);
    }
    closeRegistry();
  }

  /** Close the registry for game time; no further registrations are accepted. */
  public void closeRegistry() {
    open = false;
    closed = true;
    logger.info(
        "registry closed for game time: Mister X {} life sign, detective start stations {}",
        misterXlifeSign != null ? "sent" : "missing",
        detectiveStartStations.values());
  }

  // ----------------------------------------------------------- registration

  /** One poll cycle: check the latest live position of every pawn that has not registered yet. */
  private void pollRegistrations() {
    if (misterXlifeSign == null) {
      controller
          .getLatestPositionForDevice(misterXpawn.getUniqueId())
          .ifPresent(this::registerMisterX);
    }
    for (Device pawn : detectivePawns) {
      if (!detectiveStartStations.containsKey(pawn.getUniqueId())) {
        controller
            .getLatestPositionForDevice(pawn.getUniqueId())
            .ifPresent(position -> registerDetective(pawn, position));
      }
    }
  }

  /**
   * Any position of Mister X is accepted as a life sign - typically his hideout on the map, which
   * shows he is ready. His start station remains secret as long as the life sign does not match a
   * station.
   */
  private void registerMisterX(Position position) {
    misterXlifeSign = position;
    Optional<Station> revealed = matchStation(position, gameBoard.getStations());
    logger.info(
        "Mister X ({}) sent his life sign from lat={} lon={}",
        misterXpawn.getUniqueId(),
        position.getLatitude(),
        position.getLongitude());
    if (revealed.isPresent()) {
      logger.warn(
          "Mister X sent his life sign from {} - his cover might be blown!", revealed.get());
    }
  }

  /** A detective must report a valid, still free start station. */
  private void registerDetective(Device pawn, Position position) {
    Optional<Station> station = matchStartStation(position);
    if (station.isEmpty()) {
      logger.warn(
          "pawn {} sent position lat={} lon={} which is no valid start station - still waiting",
          pawn.getUniqueId(),
          position.getLatitude(),
          position.getLongitude());
      return;
    }
    if (detectiveStartStations.containsValue(station.get())) {
      logger.warn(
          "pawn {} sent {} which is already taken - still waiting",
          pawn.getUniqueId(),
          station.get());
      return;
    }
    detectiveStartStations.put(pawn.getUniqueId(), station.get());
    logger.info("pawn {} registered on start {}", pawn.getUniqueId(), station.get());
  }

  /** Match a reported position to the nearest start station within the tolerance. */
  private Optional<Station> matchStartStation(Position position) {
    return matchStation(position, gameBoard.getStartStations());
  }

  /** Match a reported position to the nearest of the given stations within the tolerance. */
  private Optional<Station> matchStation(Position position, Collection<Station> candidates) {
    double lat = position.getLatitude().doubleValue();
    double lon = position.getLongitude().doubleValue();
    Station nearest = null;
    double nearestMeters = Double.MAX_VALUE;
    for (Station station : candidates) {
      double meters = distanceMeters(lat, lon, station.lat(), station.lon());
      if (meters < nearestMeters) {
        nearestMeters = meters;
        nearest = station;
      }
    }
    return nearestMeters <= stationToleranceMeters ? Optional.of(nearest) : Optional.empty();
  }

  /** Haversine distance between two WGS84 coordinates in meters. */
  public static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
    final double earthRadius = 6371000d;
    double dLat = Math.toRadians(lat2 - lat1);
    double dLon = Math.toRadians(lon2 - lon1);
    double a =
        Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2)
                * Math.sin(dLon / 2);
    return earthRadius * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }

  // -------------------------------------------------------------- accessors

  /** Is the registry open for registrations? */
  public boolean isOpen() {
    return open;
  }

  /** Is the registry closed for game time, i.e. did all pawns register? */
  public boolean isClosed() {
    return closed;
  }

  /** Have all pawns sent their initial signal? */
  public boolean allRegistered() {
    return misterXlifeSign != null && detectiveStartStations.size() == detectivePawns.size();
  }

  /** The uniqueIds of the pawns that have not registered yet. */
  public List<String> missingPawns() {
    List<String> missing = new ArrayList<>();
    if (misterXlifeSign == null) {
      missing.add(misterXpawn.getUniqueId());
    }
    for (Device pawn : detectivePawns) {
      if (!detectiveStartStations.containsKey(pawn.getUniqueId())) {
        missing.add(pawn.getUniqueId());
      }
    }
    return missing;
  }

  /** The life sign of Mister X, empty before he reported. */
  public Optional<Position> getMisterXlifeSign() {
    return Optional.ofNullable(misterXlifeSign);
  }

  /** The registered start station per detective pawn uniqueId. */
  public Map<String, Station> getDetectiveStartStations() {
    return Collections.unmodifiableMap(detectiveStartStations);
  }

  /** The registered start station of a detective pawn, empty if not registered yet. */
  public Optional<Station> getStartStation(Device pawn) {
    return Optional.ofNullable(detectiveStartStations.get(pawn.getUniqueId()));
  }

  public GameBoard getGameBoard() {
    return gameBoard;
  }
}
