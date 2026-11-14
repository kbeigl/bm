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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import bm.sy.gameset.GameBoard;
import bm.sy.gameset.Modality;
import bm.sy.gameset.Station;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.rtapp.RealTimeContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Plain unit tests for the random players - no Traccar server, no Spring context. The tracker I/O
 * of the players is stubbed by overriding the protected {@code send()} hook, the observation of the
 * opponents by overriding {@code observeOpponents()}.
 */
class ScotlandYardPlayerTest {

  static GameBoard board;
  // a context without beans is enough: the stubs below never touch the controller or service
  static final RealTimeContext CONTEXT = new RealTimeContext(null, null, null, null);

  @BeforeAll
  static void loadBoard() {
    board = new GameBoard();
  }

  /** Records sent coordinates instead of using a tracker. */
  record Sent(String pawnId, double lat, double lon) {}

  static class TestMisterX extends MisterX {
    final List<Sent> sent = new ArrayList<>();
    final Map<String, Station> seen;

    TestMisterX(Device pawn, List<Device> detectives, Map<String, Station> seen, long seed) {
      super(CONTEXT, ScotlandYardPlayerTest.board, pawn, detectives, new Random(seed));
      this.seen = seen;
    }

    @Override
    public void setupTrackers() {}

    @Override
    protected void send(Device pawn, double lat, double lon) {
      sent.add(new Sent(pawn.getUniqueId(), lat, lon));
    }

    @Override
    protected Optional<Station> observe(Device opponent) {
      return Optional.ofNullable(seen.get(opponent.getUniqueId()));
    }
  }

  static class TestDetectives extends Detectives {
    final List<Sent> sent = new ArrayList<>();

    TestDetectives(List<Device> pawns, Device misterX, long seed) {
      super(CONTEXT, ScotlandYardPlayerTest.board, pawns, misterX, new Random(seed));
    }

    @Override
    public void setupTrackers() {}

    @Override
    protected void send(Device pawn, double lat, double lon) {
      sent.add(new Sent(pawn.getUniqueId(), lat, lon));
    }

    @Override
    protected Optional<Station> observe(Device opponent) {
      return Optional.empty(); // Mister X stays hidden
    }
  }

  static Device device(String uniqueId) {
    Device d = new Device();
    d.setName(uniqueId);
    d.setUniqueId(uniqueId);
    return d;
  }

  static final Device X = device("sy-misterX");
  static final List<Device> DETS = List.of(device("sy-detective-1"), device("sy-detective-2"));

  @Test
  void detectivesRegisterOnDistinctStartStations() {
    TestDetectives dets = new TestDetectives(DETS, X, 42);
    dets.register();

    assertEquals(2, dets.getOccupiedStations().size(), "distinct stations");
    for (Device pawn : DETS) {
      Station s = dets.stationOf(pawn);
      assertNotNull(s);
      assertTrue(s.start(), s + " is a start station");
    }
    assertEquals(2, dets.sent.size());
    assertEquals(dets.stationOf(DETS.get(0)).lat(), dets.sent.get(0).lat());
    assertEquals(dets.stationOf(DETS.get(0)).lon(), dets.sent.get(0).lon());
    assertEquals(2, dets.getHistory().size());
    assertTrue(dets.getHistory().stream().allMatch(Move::isPlacement));
  }

  @Test
  void tooManyDetectivesForStartStations() {
    List<Device> many = new ArrayList<>();
    for (int i = 0; i <= board.getStartStations().size(); i++) many.add(device("d" + i));
    assertThrows(IllegalStateException.class, () -> new TestDetectives(many, X, 1).register());
  }

  @Test
  void detectivesMoveLegallyAndNeverCollide() {
    TestDetectives dets = new TestDetectives(DETS, X, 7);
    dets.register();
    int rounds = 22;
    for (int round = 1; round <= rounds; round++) {
      dets.makeYourMove(round);
      assertEquals(round, dets.getRound());
      assertEquals(2, dets.getOccupiedStations().size(), "no two detectives on one station");
    }
    List<Move> moves = dets.getHistory().stream().filter(m -> !m.isPlacement()).toList();
    assertEquals(2 * rounds, moves.size(), "every pawn moved every round");
    for (Move m : moves) {
      assertTrue(board.canMove(m.from(), m.to(), m.modality()), "legal: " + m);
      assertNotEquals(Modality.FERRY, m.modality(), "detectives never take the ferry");
    }
    assertEquals(2 + 2 * rounds, dets.sent.size(), "one position per placement and move");
  }

  @Test
  void misterXsendsLifeSignFromYorkBridgeAndEntersOnFirstMove() {
    TestMisterX x = new TestMisterX(X, DETS, Map.of(), 3);
    x.register();

    assertNull(x.getMrXstart(), "start is chosen with the first move");
    assertNull(x.stationOf(X), "still hidden");
    assertEquals(1, x.sent.size());
    Sent lifeSign = x.sent.get(0);
    assertEquals(MisterX.LIFE_SIGN_LAT, lifeSign.lat(), "life sign from York Bridge");
    assertEquals(MisterX.LIFE_SIGN_LON, lifeSign.lon(), "life sign from York Bridge");
    assertTrue(
        x.nearestStation(lifeSign.lat(), lifeSign.lon()).isEmpty(),
        "the hideout does not reveal a station");

    x.makeYourMove(1);
    assertNotNull(x.getMrXstart());
    assertTrue(x.getMrXstart().start());
    assertEquals(1, x.getHistory().size(), "round 1: enter the board only");
    Move entry = x.getHistory().get(0);
    assertTrue(entry.isPlacement());
    assertEquals(1, entry.round(), "entering counts as the first move");
    assertEquals(x.getMrXstart(), entry.to());
    assertEquals(x.getMrXstart(), x.stationOf(X));

    x.makeYourMove(2);
    assertEquals(2, x.getHistory().size(), "round 2: first move along a link");
    Move first = x.getHistory().get(1);
    assertEquals(2, first.round());
    assertEquals(x.getMrXstart(), first.from());
    assertTrue(board.canMove(first.from(), first.to(), first.modality()));
    assertEquals(first.to(), x.stationOf(X));
  }

  @Test
  void misterXavoidsStartStationsAndMovesOfDetectives() {
    // both detectives sit on start stations 13 and 26
    Map<String, Station> seen =
        Map.of(
            DETS.get(0).getUniqueId(),
            board.getStation(13),
            DETS.get(1).getUniqueId(),
            board.getStation(26));
    for (long seed = 0; seed < 50; seed++) {
      TestMisterX x = new TestMisterX(X, DETS, seen, seed);
      x.register();
      x.makeYourMove(1);
      assertNotEquals(13, x.getMrXstart().number());
      assertNotEquals(26, x.getMrXstart().number());
    }
    // the first link move never targets an occupied station when alternatives exist
    Set<Integer> targets = new HashSet<>();
    for (long seed = 0; seed < 50; seed++) {
      TestMisterX x = new TestMisterX(X, DETS, seen, seed);
      x.register();
      x.makeYourMove(1); // enter the board
      x.makeYourMove(2); // first move along a link
      Move m = x.getHistory().get(1);
      if (board.getNeighbors(m.from()).size() > 1) {
        assertNotEquals(13, m.to().number(), "walked into detective: " + m);
        assertNotEquals(26, m.to().number(), "walked into detective: " + m);
      }
      targets.add(m.to().number());
    }
    assertTrue(targets.size() > 1, "random player varies his moves");
  }

  @Test
  void possibleMovesExcludeOwnPawns() {
    TestDetectives dets = new TestDetectives(DETS, X, 11);
    dets.register();
    for (Device pawn : DETS) {
      for (Move m : dets.possibleMoves(pawn)) {
        assertEquals(pawn.getUniqueId(), m.pawnId());
        assertEquals(dets.stationOf(pawn), m.from());
        assertFalse(dets.isOccupiedByOwnPawn(m.to()));
        assertEquals(1, m.round(), "next round");
      }
    }
    // no moves before placement
    TestDetectives fresh = new TestDetectives(DETS, X, 11);
    assertTrue(fresh.possibleMoves(DETS.get(0)).isEmpty());
  }

  @Test
  void nearestStationWithinTolerance() {
    ScotlandYardPlayer p = new TestDetectives(DETS, X, 1);
    Station s = board.getStation(100);
    assertEquals(s, p.nearestStation(s.lat(), s.lon()).orElseThrow());
    // ~ 1 km north of the station is no match
    assertTrue(p.nearestStation(s.lat() + 0.01, s.lon()).isEmpty());
  }

  @Test
  void moveRecord() {
    Station a = board.getStation(1), b = board.getStation(8);
    Move placement = Move.placement(0, "p", a);
    assertTrue(placement.isPlacement());
    assertEquals(0, placement.round());
    assertEquals("p enters at " + a, placement.toString());
    assertEquals(1, Move.placement(1, "p", a).round(), "Mister X enters in round 1");
    Move move = new Move(3, "p", a, b, Modality.TAXI);
    assertFalse(move.isPlacement());
    // assertEquals(a + " -TAXI-> " + b, move.toString());
    assertThrows(NullPointerException.class, () -> new Move(1, null, a, b, Modality.TAXI));
    assertThrows(NullPointerException.class, () -> new Move(1, "p", a, null, Modality.TAXI));
  }

  @Test
  void playerNeedsPawns() {
    assertThrows(IllegalArgumentException.class, () -> new TestDetectives(List.of(), X, 1));
  }
}
