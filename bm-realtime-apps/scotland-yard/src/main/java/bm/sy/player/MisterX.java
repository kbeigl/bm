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

import bm.sy.gameset.GameBoard;
import bm.sy.gameset.Modality;
import bm.sy.gameset.Station;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.rtapp.RealTimeContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Mister X - a random player with a single pawn.
 *
 * <p>On {@link #register()} he shows up on the map at his hideout {@link #LIFE_SIGN_LAT York
 * Bridge} - a position on the board, but not on a legal station - which the {@code GameRegistry}
 * accepts as his life sign: Mister X is <i>ready</i>. His first move (round 1, after the detectives
 * have moved) takes him from the hideout to a start station {@link #getMrXstart() mrXstart} that is
 * not occupied by a detective; from round 2 on he moves at random along the links. Mister X may use
 * all modalities including the ferry.
 */
public class MisterX extends ScotlandYardPlayer {

  /** Latitude of Mister X's hideout: York Bridge, Regent's Park Inner Circle, London. */
  public static final double LIFE_SIGN_LAT = 51.527660d;

  /** Longitude of Mister X's hideout: York Bridge, Regent's Park Inner Circle, London. */
  public static final double LIFE_SIGN_LON = -0.153690d;

  private Station mrXstart;

  public MisterX(RealTimeContext context, GameBoard board, Device pawn, List<Device> detectives) {
    this(context, board, pawn, detectives, new Random());
  }

  public MisterX(
      RealTimeContext context,
      GameBoard board,
      Device pawn,
      List<Device> detectives,
      Random random) {
    super(context, board, List.of(pawn), detectives, random);
  }

  @Override
  public String getName() {
    return "Mister X";
  }

  /** Show up at the hideout: Mister X is ready. */
  @Override
  public void register() {
    sendLifeSign();
  }

  /** Show Mister X on the map at his hideout York Bridge: ready to play, not on a station. */
  public void sendLifeSign() {
    send(getPawn(), LIFE_SIGN_LAT, LIFE_SIGN_LON);
    logger.info("{} is ready - showing up at his hideout York Bridge", getName());
  }

  /**
   * Round 1: Mister X leaves his hideout and enters the board at {@link #getMrXstart()} - that is
   * his first move. The start station is chosen now, after the detectives have moved, so it is not
   * occupied by an observed detective. From round 2 on he moves at random along the links.
   */
  @Override
  public void makeYourMove(int round) {
    beginRound(round);
    if (stationOf(getPawn()) == null) {
      mrXstart = chooseStart();
      placeAt(getPawn(), mrXstart);
      return;
    }
    moveAllPawns();
  }

  /** A random start station that is not occupied by an observed detective. */
  protected Station chooseStart() {
    List<Station> free = new ArrayList<>(board.getStartStations());
    free.removeAll(getOpponentStations().values());
    return pick(free.isEmpty() ? board.getStartStations() : free);
  }

  @Override
  protected boolean isAllowed(Modality modality) {
    return true; // the black ticket allows the ferry
  }

  /** Random, but never onto a station occupied by a detective (that would be the end). */
  @Override
  protected Move chooseMove(Device pawn, List<Move> options) {
    List<Move> safe =
        options.stream().filter(m -> !getOpponentStations().containsValue(m.to())).toList();
    return super.chooseMove(pawn, safe.isEmpty() ? options : safe);
  }

  public Device getPawn() {
    return pawns.get(0);
  }

  /** The station Mister X entered the board at, {@code null} before his first move. */
  public Station getMrXstart() {
    return mrXstart;
  }
}
