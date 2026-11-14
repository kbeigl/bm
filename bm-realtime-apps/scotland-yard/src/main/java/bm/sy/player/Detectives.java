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
import bm.sy.gameset.Station;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.rtapp.RealTimeContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The detectives - one random player controlling all detective pawns.
 *
 * <p>On {@link #register()} every pawn is placed on a distinct, randomly chosen start station,
 * which is what the {@code GameRegistry} expects. In every round each pawn moves at random to an
 * adjacent station (taxi, bus or underground) that is not occupied by another detective. If Mister
 * X was seen on the board, a detective adjacent to him prefers that station.
 */
public class Detectives extends ScotlandYardPlayer {

  public Detectives(RealTimeContext context, GameBoard board, List<Device> pawns, Device misterX) {
    this(context, board, pawns, misterX, new Random());
  }

  public Detectives(
      RealTimeContext context, GameBoard board, List<Device> pawns, Device misterX, Random random) {
    super(context, board, pawns, misterX == null ? List.of() : List.of(misterX), random);
  }

  @Override
  public String getName() {
    return "Detectives";
  }

  /** Place every pawn on a distinct random start station and report it. */
  @Override
  public void register() {
    List<Station> starts = new ArrayList<>(board.getStartStations());
    if (starts.size() < pawns.size()) {
      throw new IllegalStateException(
          pawns.size() + " detectives but only " + starts.size() + " start stations");
    }
    Collections.shuffle(starts, random);
    for (int i = 0; i < pawns.size(); i++) {
      placeAt(pawns.get(i), starts.get(i));
    }
  }

  /** Random, but a detective next to Mister X's last known station goes for the arrest. */
  @Override
  protected Move chooseMove(Device pawn, List<Move> options) {
    for (Move move : options) {
      if (getOpponentStations().containsValue(move.to())) {
        // logger.info("{}: {} closes in on Mister X at {}", getName(), pawn.getUniqueId(),
        // move.to());
        logger.info("{}: {} closes in on Mister X at {}", getName(), pawn.getName(), move.to());
        return move;
      }
    }
    return super.chooseMove(pawn, options);
  }

  /** The last station Mister X was seen at, empty while he is hidden. */
  public java.util.Optional<Station> getLastSeenMisterX() {
    return getOpponentStations().values().stream().findFirst();
  }
}
