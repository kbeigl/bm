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
package bm.traccar.rtapp;

import bm.traccar.generated.model.dto.User;
import bm.traccar.rt.RealTimeController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
public class RealTimeRunner implements ApplicationRunner {
  private final RealTimeService realTimeService;

  private static final Logger logger = LoggerFactory.getLogger(RealTimeRunner.class);

  private final RealTimeController controller;
  private final ConfigurableApplicationContext applicationContext;
  private final RealTimeContext context;

  @Value("${traccar.name}")
  private String name;

  @Value("${traccar.password}")
  private String password;

  @Value("${traccar.email}")
  private String email;

  @Value("${traccar.host}")
  private String host;

  private User realtimeAccount;

  RealTimeRunner(
      RealTimeController controller,
      ConfigurableApplicationContext applicationContext,
      RealTimeContext context,
      RealTimeService realTimeService) {
    this.controller = controller;
    this.applicationContext = applicationContext;
    this.context = context;
    this.realTimeService = realTimeService;
  }

  @Override
  public void run(ApplicationArguments args) throws Exception {
    logger.debug("RealTimeRunner started with arguments: {}", args.getOptionNames());

    logger.info("Starting realtime login for configured Traccar host '{}'", host);
    // what about the host here? should be set ..
    loginRealTimeAccountAtTraccar(email, password);

    logger.info("RealTimeService running ...");
  }

  // wrong approach: we need to login with the admin user (created in
  // BaseRealTimeAppTest.Initializer)
  // and use the returned User object to set the RealTimeContext's realtimeUser.
  // Otherwise we have a mismatch between the user created in the server and the user used in the
  // RealTimeService.
  // realtimeAccount = new User();
  // realtimeAccount.setName(name);
  // realtimeAccount.setPassword(password);
  // realtimeAccount.setEmail(email);

  /**
   * The RealTimeService can only run with an existing Traccar user account!
   *
   * <p>In a first authentication step, the RealTimeService logs in with the provided credentials
   * and retrieves the User object from Traccar. This Traccar user provides the necessary
   * permissions and context for all actions in the scenario.
   *
   * <p>For the time being the complete app is designed to run with a single user.
   *
   * <p>Logs the RealTimeController into Traccar with the provided credentials. If login fails,
   * initiates a graceful shutdown of the application.
   *
   * @throws Exception if an error occurs during login
   */
  private void loginRealTimeAccountAtTraccar(String email, String password) throws Exception {

    context.getApi().setBasicAuth(email, password);
    // retrieve the existing User object from the Traccar server
    realtimeAccount = context.getApi().getSessionApi().getSessionUser();
    // Traccar never returns the password, keep it for subsequent REST calls
    realtimeAccount.setPassword(password);

    logger.info(
        "Login RealTimeController for '{}' to traccar server '{}` ...",
        realtimeAccount.getEmail(),
        host);
    boolean success = controller.loginAndInitialize(realtimeAccount);
    if (success) {
      User loggedIn = controller.getControllerUser().orElse(realtimeAccount);
      logger.info("RTController started and logged {} in successfully.", loggedIn.getEmail());
      context.setRealtimeUser(loggedIn);
    } else {
      logger.error(
          "Bad credentials - cannot run RealTimeService without valid admin on host '{}'", host);
      gracefulShutdown();
    }
  }

  private void gracefulShutdown() {
    logger.info("Initiating graceful shutdown of RealTimeService...");
    int exitCode = SpringApplication.exit(applicationContext, () -> 1);
    System.exit(exitCode);
  }
}
