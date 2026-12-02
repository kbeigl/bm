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
package bm.traccar.api;

import bm.traccar.generated.api.UsersApi;
import bm.traccar.generated.model.dto.*;
import bm.traccar.invoke.auth.HttpBasicAuth;
import java.util.List;

/**
 * This interface defines the platonic OpenAPI methods provided by the (generated) API from the
 * traccar yaml definition. It can be replaced by any other implementation. Higher level methods are
 * implemented in the ApiService based on these platonic methods.
 *
 * <p>Java Developer friendly method names subdivided into sub-APIs. Hide REST implementation and
 * provide traccar entities for Client applications. Nested interfaces mimic the API method call URL
 * Every subAPI offers the existing methods of the http methods PUT, GET, POST, DELETE, etc. as
 * defined in the OpenAPI specification.
 *
 * <p><b>Exception Contract:</b> All methods across all sub-APIs may throw {@link ApiException} (an
 * unchecked {@link RuntimeException}) on communication failures, authentication problems, or server
 * errors (translated transparently from {@code RestClientException} via AOP). Catching it is
 * optional at compile time but strongly advised for robust client communication. Sub-API method
 * signatures do not declare {@code throws ApiException} to maintain clean and consistent contracts.
 */
public interface Api {

  // interface Auth and conection handling
  // authentication and other ApiClient methods
  void setBasicAuth(String mail, String password);

  HttpBasicAuth getBasicAuth();

  void setBearerToken(String token);

  void setBasePath(String host);

  String getAuthentication();

  /** An action executed with the API authenticated as another user. */
  @FunctionalInterface
  interface ApiAction {
    void run() throws Exception;
  }

  /**
   * Run an action authenticated as {@code user} and restore the previous authentication afterwards.
   * Uses {@link User#getPassword()} for BasicAuth credentials.
   *
   * @param user the user to authenticate as (must have password set)
   * @param action the action to execute
   * @throws Exception if the action throws an exception
   */
  void runAs(User user, ApiAction action) throws Exception;

  /**
   * Run an action authenticated as {@code user} with the given {@code password} and restore the
   * previous authentication afterwards.
   *
   * @param user the user to authenticate as
   * @param password the password to use for BasicAuth
   * @param action the action to execute
   * @throws Exception if the action throws an exception
   */
  void runAs(User user, String password, ApiAction action) throws Exception;

  // sub-API access -----------------------------------------------------------
  // One getter per Traccar sub-API (REST tag). The getters are the single public
  // entry point to the sub-APIs; implementations must not expose the sub-APIs
  // in any other way (i.e. no public fields).

  /** Sub-API for <a href="https://www.traccar.org/api-reference/#tag/Server">/server</a>. */
  Api.Server getServerApi();

  /** Sub-API for <a href="https://www.traccar.org/api-reference/#tag/Session">/session</a>. */
  Api.Session getSessionApi();

  /** Sub-API for <a href="https://www.traccar.org/api-reference/#tag/Users">/users</a>. */
  Api.Users getUsersApi();

  /** Sub-API for <a href="https://www.traccar.org/api-reference/#tag/Devices">/devices</a>. */
  Api.Devices getDevicesApi();

  /**
   * Sub-API for <a href="https://www.traccar.org/api-reference/#tag/Permissions">/permissions</a>.
   */
  Api.Permissions getPermissionsApi();

  // sub-API definitions ------------------------------------------------------
  // The sub-API interfaces define the platonic OpenAPI methods for each REST tag, i.e. operationId.
  // They are implemented by the ApiService and can be replaced by any other implementation.
  // The sub-API interfaces are nested inside the Api interface to mimic the API method call URL
  // and to provide a clean and consistent contract for the client application.
  // each sub api defines a *** Platonic layer ***
  //    one method per operationId, mirroring the generated parameter list,
  //    named <verb><Entity>[ById]: create, update, delete, get (single),
  //             get<Entity>s (list, all optional parameters nullable).
  // and a *** Convenience layer ***
  //    overloads / helpers (getAll…​, search…​, create…​WithCredentials).

  interface Server {
    bm.traccar.generated.model.dto.Server getServer(); // GET

    bm.traccar.generated.model.dto.Server updateServer(
        bm.traccar.generated.model.dto.Server server); // PUT

    // operationId mapping to generated API methods - remaining
    // see output of API generator for the generated methods
    // get  /server/geocode. 	 serverGeocodeGet
    // get  /server/timezones. 	 serverTimezonesGet
    // post /server/file/{path}. serverFilePathPost
    // get  /server/gc. 	 	 serverGcGet
    // get  /server/cache. 	 	 serverCacheGet
    // post /server/reboot. 	 serverRebootPost
  }

  interface Session {

    User createSession(String mail, String password); // POST

    User getSession(String token); // GET

    void deleteSession(); // DELETE

    // post /session/token. 	 	 	 sessionTokenPost
    // post /session/token/revoke. 	     sessionTokenRevokePost
    //  get /session/openid/auth. 	 	 sessionOpenidAuthGet
    //  get /session/openid/callback. 	 sessionOpenidCallbackGet

    // derived helper methods for convenience -------------

    String createSessionGetJsessionId(String mail, String password); // POST

    String getSessionGetJsessionId(String token); // GET

    /**
     * Get the currently authenticated user based on the active authentication method.
     *
     * <p>This method automatically detects the current authentication type and retrieves the user
     * information accordingly:
     *
     * <ul>
     *   <li>For <b>BasicAuth</b>: Creates a session to retrieve user info (required by Traccar)
     *   <li>For <b>BearerToken</b>: Retrieves the session information associated with the token
     * </ul>
     *
     * <p><b>Session Creation:</b> When using BasicAuth, this method creates a session because
     * Traccar's GET /session endpoint only supports token query parameters or existing session
     * cookies - it does not support raw BasicAuth headers. When you access /session in a browser,
     * you already have a JSESSIONID cookie from logging into the web UI.
     *
     * <p><b>WebSocket Impact:</b> If you're using BasicAuth and have an active WebSocket connection
     * with the same credentials, calling this method creates a new session which may affect the
     * WebSocket. To avoid this, use a BearerToken instead.
     *
     * @return the current user based on active authentication (BasicAuth or BearerToken)
     * @throws ApiException if no authentication is set or if the user cannot be retrieved
     * @see <a href="https://www.traccar.org/api-reference/#tag/Session/operation/getSession">GET
     *     /session</a>
     */
    User getSessionUser(); // GET
  }

  interface Users {

    User createUser(User user); // POST

    User updateUser(Long id, User user); // PUT

    void deleteUser(Long id); // DELETE

    /**
     * Get a single user by ID
     *
     * <p>Note: This method is implemented using usersGet with userId parameter as the generated API
     * doesn't yet have a usersIdGet method corresponding to GET /users/{id} as listed in the
     * OpenAPI specification <a
     * href="https://www.traccar.org/api-reference/#tag/Users/operation/getUsersId">getUsersId</a>.
     *
     * <p>http://localhost/api/users/819 works in browser, but not in generated API
     */
    User getUser(Long id); // GET

    /**
     * @see UsersApi#usersGet(String, Integer, Integer, String)
     */
    List<User> getUsers(String userId, Integer limit, Integer offset, String keyword); // GET

    // post /users/totp.   usersTotpPost

    /** Search keyword filter (searches name, email) */
    List<User> searchAllUsers(String keyword);

    // check role - userId - Can only be used by admin or manager users
    // clarify managedId lookup
    // List<User> getAllUsers(String userId);
    // List<User> searchAllUsers(String userId, String keyword);

    // derived helper methods for convenience -------------

    /** Create a regular user with credentials (admin = false) */
    User createUserWithCredentials(String name, String pwd, String mail);

    /** Create an admin user with credentials (admin = true) */
    User createAdminWithCredentials(String name, String pwd, String mail);

    /** Create a manager user with credentials and user limit not 0 */
    User createManagerWithCredentials(String name, String pwd, String mail, Integer userLimit);

    /** Create a manager user with credentials, user limit not 0 and device limit */
    User createManagerWithCredentials(
        String name, String pwd, String mail, Integer userLimit, Integer deviceLimit);

    // helpers to check User Roles (does not map to REST API)

    /** User role enumeration for Traccar users */
    enum TraccarRole {
      REG_USER,
      MANAGER,
      ADMIN,
      VIRTUAL_ADMIN
    }

    /**
     * Get the traccar role of a user
     *
     * <p>Can be used in all *Api methods to check if the user has the right role to perform an
     * action. For example, only ADMIN and MANAGER users can create new users, while REG_USER can
     * only read their own data.
     *
     * @param user the user to check
     * @return the role of the user (REG_USER, MANAGER, ADMIN, or VIRTUAL_ADMIN)
     */
    TraccarRole getTraccarRole(User user);

    //    @Deprecated // use getRole(user) instead
    //    boolean isAdmin(User user);
    //    @Deprecated // use getRole(user) instead
    //    boolean isManager(User user);
    //    @Deprecated // use getRole(user) instead
    //    boolean isRegularUser(User user);
  }

  interface Devices {

    Device createDevice(Device device); // POST

    Device updateDevice(Long deviceId, Device device); // PUT

    void deleteDevice(Long deviceId); // DELETE

    /* currently no parameters and used by ITests for prototyping.
     * parameters can be added as needed,
     * but we can also use the generic getDevices and filter on the client side.
     * For example, we can add a userId parameter to get only devices of a specific user,
     * The latter is more flexible and does not require changes to the API,
     * but it can be less efficient if there are many devices.
     */
    // Devices.getDevices() has no parameters,
    // while Users.getUsers(userId, limit, offset, keyword) mirrors the generated signature fully.
    List<Device> getDevices(); // GET

    // helper methods below based on generic calls above ------------

    // Device createDeviceForUser(String name, String uniqueId, String userMail);
  }

  interface Permissions {

    void createPermission(Permission permission); // POST

    void deletePermission(Permission permission); // DELETE

    /* experimental ! ---------------------------------
    default Permission userPermission(User user, User managedUser) {
    	Permission permission = new Permission();
    	permission.setUserId(user.getId());
    	permission.setManagedUserId(managedUser.getId());
    	return permission;
    }
    */
  }
}
