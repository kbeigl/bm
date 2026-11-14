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

import bm.traccar.generated.model.dto.Device;
import java.util.List;

/**
 * A participant of a Scotland Yard game that is driven by the game (the {@code ScotlandYard}
 * scenario or a game manager).
 *
 * <p>The life cycle mirrors the game flow:
 *
 * <ol>
 *   <li>{@link #setupTrackers()} - obtain a tracker for every pawn of the player
 *   <li>{@link #register()} - send the initial signal expected by the {@code GameRegistry}
 *   <li>{@link #makeYourMove(int)} - once per round, invoked by the game
 * </ol>
 */
public interface Player {

  /** Display name of the player, e.g. {@code Mister X} or {@code Detectives}. */
  String getName();

  /** The pawns (devices) moved by this player, in a fixed order. */
  List<Device> getPawns();

  /** Look up (or create) the trackers of all pawns; must be called before any move. */
  void setupTrackers();

  /**
   * Send the initial signal for the registration phase: detectives report their start stations,
   * Mister X only a life sign.
   */
  void register();

  /**
   * Move all pawns of this player for the given round. Invoked by the game once per round after the
   * registry closed.
   *
   * @param round the current round, {@code 1 .. nrOfRounds}
   */
  void makeYourMove(int round);
}
