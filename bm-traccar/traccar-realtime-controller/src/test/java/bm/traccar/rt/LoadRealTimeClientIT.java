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
package bm.traccar.rt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import bm.gps.tracker.TrackerOsmAnd;
import bm.gps.tracker.TrackerRegistration;
import bm.traccar.BaseRealTimeClientTest;
import java.util.concurrent.TimeUnit;
import org.apache.camel.CamelContext;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
class LoadRealTimeClientIT extends BaseRealTimeClientTest {
  private static final Logger logger = LoggerFactory.getLogger(LoadRealTimeClientIT.class);

  @Autowired TrackerRegistration registrationService;
  @Autowired private ApplicationContext applicationContext;
  @Autowired private CamelContext camel;

  @Test
  void switchRealtimeUserTest() throws Exception {

    logger.info("Verifying that the current controller user is admin.");
    assertCurrentUser(scenario.admin.getEmail());

    logger.info("Switching realtime session to manager: {}", scenario.manager.getEmail());
    assertTrue(
        rtController.switchAndInitialize(scenario.manager),
        "RealTimeController switchAndInitialize failed for manager.");
    assertCurrentUser(scenario.manager.getEmail());

    // wait for initial WebSocket messages to arrive on the fresh connection
    sleep(3000);

    // switch back to admin so other tests in this class see the expected session
    assertTrue(
        rtController.switchAndInitialize(scenario.admin),
        "RealTimeController switchAndInitialize failed when switching back to admin.");
    assertCurrentUser(scenario.admin.getEmail());
  }

  /** Asserts that the controller is authenticated and the current user has the given email. */
  private void assertCurrentUser(String email) {
    rtController
        .getControllerUser()
        .ifPresentOrElse(
            user -> {
              logger.info("Logged in user: {} (id={})", user.getEmail(), user.getId());
              assertThat(user.getEmail()).isEqualTo(email);
            },
            () -> {
              throw new AssertionError("No user is logged in, expected: " + email);
            });
    assertTrue(rtController.isAuthenticated());
  }

  @Test
  void lifecycleTest() throws Exception {

    logger.info("Verifying that the Spring context loads correctly.");
    assertThat(rtController).isNotNull();
    assertThat(scenario).isNotNull();
    // assertThat(client).isNotNull();

    logger.info("Verifying that Scenario loads correctly.");
    assertNotNull(scenario.admin, "admin is not set");
    assertNotNull(scenario.admin.getPassword(), "admin.password is not set");
    // check BasicAuth set in Api client

    logger.info("Verifying that Controller loads correctly.");
    rtController
        .getControllerUser()
        .ifPresentOrElse(
            user -> {
              logger.info("Logged in user: {} (id={})", user.getEmail(), user.getId());
              assertThat(user.getEmail()).isEqualTo(scenario.admin.getEmail());
            },
            () -> {
              throw new AssertionError("No user is logged in after initialization.");
            });
    assertTrue(rtController.isAuthenticated());
    assertEquals(4, rtController.getAllUsers().size());
    assertEquals(4, rtController.getAllDevices().size());

    // go through controller methods

  }

  //  @Test
  void routeLifecycleTest() throws Exception {
    String uniqueId = "123456789"; // scenario.runnerDevice.getUniqueId();
    String safeId = uniqueId == null ? "" : uniqueId.replaceAll("[^A-Za-z0-9_-]", "_");
    String routeId = "send-osmand-route-" + safeId;

    // ensure no route initially (or previous runs cleaned up)
    assertThat(camel.getRouteController().getRouteStatus(routeId)).isNull();

    // register tracker twice and assert same instance and only one route exists
    TrackerOsmAnd t1 = registrationService.registerTracker(uniqueId);
    TrackerOsmAnd t2 = registrationService.registerTracker(uniqueId);
    assertThat(t1).isSameAs(t2);

    // allow camel to start the route
    TimeUnit.MILLISECONDS.sleep(50);

    long count = camel.getRoutes().stream().filter(r -> routeId.equals(r.getId())).count();
    assertEquals(1, count, "Expected exactly one route with id " + routeId);
    assertThat(camel.getRouteController().getRouteStatus(routeId)).isNotNull();

    // destroy the singleton and assert the route is removed
    ConfigurableApplicationContext cac = (ConfigurableApplicationContext) applicationContext;
    DefaultListableBeanFactory dlbf = (DefaultListableBeanFactory) cac.getBeanFactory();
    String beanName = "tracker-" + uniqueId;
    if (dlbf.containsSingleton(beanName)) dlbf.destroySingleton(beanName);

    // allow Camel time to remove the route via @PreDestroy
    TimeUnit.MILLISECONDS.sleep(100);
    assertThat(camel.getRouteController().getRouteStatus(routeId)).isNull();
  }
}
