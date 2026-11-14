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

import bm.traccar.api.Api;
import bm.traccar.api.ApiException;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Position;
import bm.traccar.generated.model.dto.User;
import bm.traccar.ws.WebSocketRoute;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The Controller encapsulates all the logic for communicating with the Traccar server.
 *
 * <p>It handles authentication, fetches the initial state via the REST API, and then connects to
 * the WebSocket to receive and process live updates, feeding everything into the thread-safe state
 * manager, i.e. the RealTimeModel.
 *
 * <p>RealTimeController remains the sole public component for interacting with the client from
 * outside this package.
 */
@Component
public class RealTimeController { // actually more of an authorized Observer !
  private static final Logger logger = LoggerFactory.getLogger(RealTimeController.class);

  private final RealTimeManager stateManager;

  private final Api api;
  private final WebSocketRoute liveConnection;

  /**
   * The currently logged-in user of this realtime session. Set at the end of a successful {@link
   * #loginAndInitialize(User)} and cleared on {@link #shutdown()}. MUST have the password set for
   * reconnection.
   */
  private volatile User controllerUser;

  public RealTimeController(RealTimeManager stateManager, Api api, WebSocketRoute liveConnection) {
    this.api = api;
    this.stateManager = stateManager;
    this.liveConnection = liveConnection;
  }

  /**
   * Authenticates with the server, loads initial data, and connects to the WebSocket.
   *
   * <p>Note that the controller user must have the password set and the necessary permissions to
   * access the required data. The controller user is not returned. If the login fails, the method
   * returns false and no further actions are taken.
   *
   * @return true if initialization was successful, false otherwise.
   */
  public boolean loginAndInitialize(User controllerUser) throws Exception {

    try {
      api.setBasicAuth(controllerUser.getEmail(), controllerUser.getPassword());
      this.controllerUser = api.getSessionApi().getSessionUser();
      // Traccar never returns the password
      this.controllerUser.setPassword(controllerUser.getPassword());
      // now the controllerUser can be used for all internal API calls and WebSocket login
      logger.info("Login successful for user: {}", this.controllerUser.getEmail());

      loadInitialServerEntities(); // via API
      
    } catch (ApiException e) {
      // if login fails, controller user is cleared
      this.controllerUser = null;
      logger.error("Login failed: {}", e.getMessage());
      return false;
    }

    // connect WebSocket with credentials and session cookie
    try {
      liveConnection.loginWebSocket(controllerUser);
    } catch (Exception e) {
      logger.error("WebSocket connection failed: {}", e.getMessage());
      return false;
    }

    logger.info("User logged in: {}", getControllerUser().map(User::getName).orElse("N/A"));
    return true;
  }

  /**
   * Before connecting to the WebSocket, load the initial set of users and devices from the server
   * via the REST API. Note that only entities that the logged-in user has permission to see will be
   * returned by the API.
   *
   * @throws ApiException
   */
  private void loadInitialServerEntities() throws ApiException {
	  // always execute api calls with the controllerUser credentials
      api.setBasicAuth(controllerUser.getEmail(), controllerUser.getPassword());

    List<User> initialUsers = new ArrayList<>();
    // following line should verify that credentials are correct ..
    initialUsers = api.getUsersApi().getUsers(null, null, null, null);
    // .. proceed with correct credentials
    logger.info("--- Loading initial users from server...   ---");
    // users from other tests are listed! -> permission management
    initialUsers.forEach(u -> logger.info("User.id{}: {}", u.getId(), u.getEmail()));
    stateManager.loadInitialUsers(initialUsers);
    logger.debug("Initial users loaded: " + stateManager.getAllUsers());

    logger.info("--- Loading initial devices from server... ---");
    List<Device> initialDevices = new ArrayList<>();
    initialDevices = api.getDevicesApi().getDevices();
    initialDevices.forEach(u -> logger.info("Device.id{}: {}", u.getId(), u.getName()));
    stateManager.loadInitialDevices(initialDevices);
    logger.debug("Initial devices loaded: " + stateManager.getAllDevices());

    // Positions are not loaded and only collected live after scenario start
  }

  /**
   * Switches the realtime session to another user.
   *
   * <p>Cleans up the current session (WebSocket route and state) via {@link #shutdown()} and starts
   * a fresh session for the given user via {@link #loginAndInitialize(User)}.
   *
   * @param user the user to switch to (email and password must be set)
   * @return true if the new session was initialized successfully, false otherwise.
   */
  public boolean switchAndInitialize(User user) throws Exception {
    logger.info("Switching realtime session to user: {}", user.getEmail());
    shutdown();
    return loginAndInitialize(user);
  }

  public void shutdown() {
    try {
      String wsRouteId = "traccarWebSocketDynamicRoute";
      if (liveConnection.getContext().getRouteController().getRouteStatus(wsRouteId) != null) {
        liveConnection.getContext().getRouteController().stopRoute(wsRouteId);
        liveConnection.getContext().removeRoute(wsRouteId);
        logger.info("Stopped and removed WebSocket route: {}", wsRouteId);
      }
    } catch (Exception e) {
      logger.error("Error during shutdown of WebSocket route: ", e);
    }
    this.controllerUser = null;
    stateManager.clear();
  }

  // longterm: generalize with generic methods ------------

  public void addOrUpdatePosition(Position position) {
    stateManager.addOrUpdatePosition(position);
  }

  public void addOrUpdateDevice(Device device) {
    stateManager.addOrUpdateDevice(device);
  }

  // read only access methods for stateManager ------------

  /*
   * TODO use Optional<Entity> in RTManager and return Entity in RTController,
   * Controller can decide how to handle missing entities. Less and cleaner code.
   * Centralize handling of missing entities in the controller.
   */

  /**
   * Currently logged-in user of this realtime session. Retrieves the current user and returns it as
   * an Optional. If no user is logged in, the Optional will be empty.
   *
   * @return Optional containing the current User, empty if no user is logged in
   */
  public Optional<User> getControllerUser() {
    return Optional.ofNullable(controllerUser);
  }

  public boolean isAuthenticated() {
    return controllerUser != null;
  }

  // longterm: generalize with generic methods ------------

  // --- natural key access (preferred) -------------------
  // Application code addresses devices by uniqueId and users by email.
  // Database ids may appear in returned DTOs but never cross this boundary as
  // parameters.
  // consider setting DTO ids to null in the controller before returning them to
  // the application.

  /**
   * Finds the Device for a given uniqueId, or Optional.empty() if not found.
   *
   * @param uniqueId the unique identifier of the device
   * @return Optional containing Device if present, otherwise empty
   * @see RealTimeManager#findDeviceByUniqueId(String)
   */
  public Optional<Device> getDeviceByUniqueId(String uniqueId) {
    return stateManager.findDeviceByUniqueId(uniqueId);
  }

  /**
   * Get the latest position for the device identified by uniqueId.
   *
   * @param uniqueId the unique identifier of the device
   * @return Optional containing the latest Position, or empty if device unknown or no position yet
   */
  public Optional<Position> getLatestPositionForDevice(String uniqueId) {
    return stateManager.getLatestPositionForDevice(uniqueId);
  }

  /**
   * Waits for a position to be available for the specified device.
   *
   * @param uniqueId the unique identifier of the device
   * @param timeoutMs the timeout in milliseconds
   * @return the latest position for the device, or null if not available within timeout
   * @throws InterruptedException if the thread is interrupted while waiting
   */
  public Position awaitPositionForDevice(String uniqueId, long timeoutMs)
      throws InterruptedException {
    long start = System.currentTimeMillis();
    while ((System.currentTimeMillis() - start) < timeoutMs) {
      Optional<Position> posOpt = getLatestPositionForDevice(uniqueId);
      if (posOpt.isPresent()) {
        return posOpt.get();
      }
      Thread.sleep(100L);
    }
    return null;
  }

  /**
   * Finds the User for a given email (the natural key of a Traccar user).
   *
   * @param email the user's email / login name
   * @return Optional containing User if present, otherwise empty
   */
  public Optional<User> getUserByEmail(String email) {
    return stateManager.getUserByEmail(email);
  }

  /** Returns a copy of the list of all users. */
  public List<User> getAllUsers() {
    return new ArrayList<>(stateManager.getAllUsers());
  }

  /** Returns a copy of the list of all devices. */
  public List<Device> getAllDevices() {
    return new ArrayList<>(stateManager.getAllDevices());
  }
}
