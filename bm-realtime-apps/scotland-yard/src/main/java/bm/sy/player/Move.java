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

import bm.sy.gameset.Modality;
import bm.sy.gameset.Station;
import java.util.Objects;

/**
 * One move of a pawn, kept in the move history of a {@link ScotlandYardPlayer}.
 *
 * @param round the round of the move, {@code 0} for the placement on a start station during
 *     registration, {@code 1} for Mister X entering the board with his first move
 * @param pawnId the {@code uniqueId} of the moved pawn (device)
 * @param from the station before the move, {@code null} for a placement
 * @param to the station after the move
 * @param modality the ticket used, {@code null} for a placement
 */
public record Move(int round, String pawnId, Station from, Station to, Modality modality) {

  public Move {
    Objects.requireNonNull(pawnId, "pawnId");
    Objects.requireNonNull(to, "to");
  }

  /** The placement of a pawn on a station without using a link. */
  public static Move placement(int round, String pawnId, Station start) {
    return new Move(round, pawnId, null, start, null);
  }

  /** Was this a placement rather than a move along a link? */
  // to be refined with geo coordinates ...
  public boolean isPlacement() {
    return from == null;
  }

  @Override
  public String toString() {
    return isPlacement()
        ? pawnId + " enters at " + to
        // : pawnId + " round " + round + ": " + from + " -" + modality + "-> " + to;
        : pawnId + "\t: " + from + " -" + modality + "-> " + to;
  }
}
