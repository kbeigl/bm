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

import bm.traccar.scenario.BaseScenarioTest;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ScotlandYardInstancesIT extends BaseScenarioTest {
  protected static final Logger logger = LoggerFactory.getLogger(ScotlandYardInstancesIT.class);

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

    // full game in one line
    // executeScenario( new ScotlandYard() );

    // full game in three phases
    Properties props = new Properties();
    props.setProperty(ScotlandYard.PROP_ROUNDS, "3");
    ScotlandYard game = new ScotlandYard(props);

    // setup users, pawns, open registry (host becomes game manager)
    initScenario(game);
    // setup trackers, register, await registrations, play the rounds
    runScenario(game);
    // cleanup users and pawns
    shutdownScenario(game);
    
  }
  
  // simulate multiple SY instances in parallel with different users and pawns
  // start SY with admin > manager > setup users > await registrations
  // start SY with mrx > setup users > register 
  // start SY with detectives > setup users > register 

}
