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
package bm.traccar.api.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import bm.traccar.api.ApiException;
import bm.traccar.api.BaseIntegrationTest;
import bm.traccar.generated.model.dto.Device;
import bm.traccar.generated.model.dto.Permission;
import bm.traccar.generated.model.dto.User;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;

public class PermissionsApiIT extends BaseScenarioTest {
  private static final Logger logger = LoggerFactory.getLogger(BaseIntegrationTest.class);

  /** Use the manager to create permissions for users and their devices. */
  @Test
  void managerUserDeviceTests() {

    api.setBasicAuth(scenario.manager.getEmail(), scenario.manager.getPassword());
    assertEquals(
        0,
        usersApi.getUsers(null, null, null, null).size(),
        "manager should have no users initially");
    assertEquals(0, devicesApi.getDevices().size(), "manager should have no devices initially");

    api.setBasicAuth(scenario.admin.getEmail(), scenario.admin.getPassword());
    // set permission for manager to manage hide and seek users
    Permission managerHide = userPermission(scenario.manager, scenario.hide);
    Permission managerSeek = userPermission(scenario.manager, scenario.seek);
    // and to access the players' devices
    Permission managerRunner = devicePermission(scenario.manager, scenario.runnerDevice);
    Permission managerChaser1 = devicePermission(scenario.manager, scenario.chaser1Device);
    Permission managerChaser2 = devicePermission(scenario.manager, scenario.chaser2Device);
    for (Permission p :
        new Permission[] {
          managerHide, managerSeek, managerRunner, managerChaser1, managerChaser2
        }) {
      logger.info("Create Permission: {}", p);
      permissionApi.createPermission(p);
    }

    // ... and the manager takes over from here
    api.setBasicAuth(scenario.manager.getEmail(), scenario.manager.getPassword());
    assertEquals(
        Set.of(scenario.hide.getId(), scenario.seek.getId()),
        userIds(usersApi.getUsers(String.valueOf(scenario.manager.getId()), null, null, null)),
        "manager manages hide and seek");
    assertEquals(
        Set.of(
            scenario.runnerDevice.getId(),
            scenario.chaser1Device.getId(),
            scenario.chaser2Device.getId()),
        deviceIds(devicesApi.getDevices()),
        "manager has access to the players' devices");

    // set permission for hide user with one device
    Permission hideRunner = devicePermission(scenario.hide, scenario.runnerDevice);
    // set permission for seek user with two devices
    Permission seekChaser1 = devicePermission(scenario.seek, scenario.chaser1Device);
    Permission seekChaser2 = devicePermission(scenario.seek, scenario.chaser2Device);
    for (Permission p : new Permission[] {hideRunner, seekChaser1, seekChaser2}) {
      logger.info("Create Permission: {}", print(p));
      permissionApi.createPermission(p);
    }

    // verify as the players themselves: GET /devices returns only the devices they can access
    api.setBasicAuth(scenario.hide.getEmail(), scenario.hide.getPassword());
    assertEquals(
        Set.of(scenario.runnerDevice.getId()),
        deviceIds(devicesApi.getDevices()),
        "hide has exactly one device");
    api.setBasicAuth(scenario.seek.getEmail(), scenario.seek.getPassword());
    assertEquals(
        Set.of(scenario.chaser1Device.getId(), scenario.chaser2Device.getId()),
        deviceIds(devicesApi.getDevices()),
        "seek has exactly two devices");

    // cleanup - keep the other tests independent of this one
    api.setBasicAuth(scenario.manager.getEmail(), scenario.manager.getPassword());
    for (Permission p : new Permission[] {hideRunner, seekChaser1, seekChaser2}) {
      permissionApi.deletePermission(p);
    }
    api.setBasicAuth(scenario.admin.getEmail(), scenario.admin.getPassword());
    for (Permission p :
        new Permission[] {
          managerHide, managerSeek, managerRunner, managerChaser1, managerChaser2
        }) {
      permissionApi.deletePermission(p);
    }
    assertTrue(
        usersApi.getUsers(String.valueOf(scenario.manager.getId()), null, null, null).isEmpty(),
        "manager manages nobody after cleanup");
  }

  //  21:48:30.967 INFO  BaseIntegrationTest - Create Permission: class Permission {
  //	    userId: 2146
  //	    deviceId: 1362
  //	    groupId: null
  //	    geofenceId: null
  //	    notificationId: null
  //	    calendarId: null
  //	    attributeId: null
  //	    driverId: null
  //	    managedUserId: null
  //	    commandId: null
  //	}

  private String print(Permission p) {
    return "Permission {\n"
        + "\tuserId: "
        + p.getUserId()
        + "\n"
        + "\tdeviceId: "
        + p.getDeviceId()
        + "\n"
        + "\tgroupId: "
        + p.getGroupId()
        + "\n"
        + "\tgeofenceId: "
        + p.getGeofenceId()
        + "\n"
        + "\tnotificationId: "
        + p.getNotificationId()
        + "\n"
        + "\tcalendarId: "
        + p.getCalendarId()
        + "\n"
        + "\tattributeId: "
        + p.getAttributeId()
        + "\n"
        + "\tdriverId: "
        + p.getDriverId()
        + "\n"
        + "\tmanagedUserId: "
        + p.getManagedUserId()
        + "\n"
        + "\tcommandId: "
        + p.getCommandId()
        + "\n"
        + "}";
  }

  private static Permission userPermission(User manager, User managedUser) {
    Permission permission = new Permission();
    permission.setUserId(manager.getId());
    permission.setManagedUserId(managedUser.getId());
    return permission;
  }

  private static Permission devicePermission(User user, Device device) {
    Permission permission = new Permission();
    permission.setUserId(user.getId());
    permission.setDeviceId(device.getId());
    return permission;
  }

  private static Set<Long> userIds(List<User> users) {
    return users.stream().map(User::getId).collect(Collectors.toSet());
  }

  private static Set<Long> deviceIds(List<Device> devices) {
    return devices.stream().map(Device::getId).collect(Collectors.toSet());
  }

  /** Use admin to create a permission for the manager to manage the hide user. */
  @Test
  void adminManagerUserTests() {
    api.setBasicAuth(scenario.admin.getEmail(), scenario.admin.getPassword());
    usersApi
        .getUsers(null, null, null, null)
        .forEach(u -> logger.info("User: {} {} {}", u.getEmail(), u.getId(), u.getPassword()));

    Permission permission = new Permission();
    permission.setUserId(scenario.manager.getId());
    permission.setManagedUserId(scenario.hide.getId());

    logger.info("Create Permission: {}", permission);
    permissionApi.createPermission(permission);

    // the manager now manages 'hide' but not 'seek': GET /users?userId=<manager>
    Set<Long> managed =
        usersApi.getUsers(String.valueOf(scenario.manager.getId()), null, null, null).stream()
            .map(User::getId)
            .collect(Collectors.toSet());
    assertEquals(Set.of(scenario.hide.getId()), managed, "manager manages hide only");

    // and the link can be removed again - cleans up test
    permissionApi.deletePermission(permission);
    managed =
        usersApi.getUsers(String.valueOf(scenario.manager.getId()), null, null, null).stream()
            .map(User::getId)
            .collect(Collectors.toSet());
    assertTrue(managed.isEmpty(), "manager manages nobody after deletePermission");

    // an incomplete permission (owner only) is still rejected by the server
    Permission invalid = new Permission();
    invalid.setUserId(scenario.manager.getId());
    ApiException exception =
        assertThrows(
            ApiException.class,
            () -> permissionApi.createPermission(invalid),
            "Expected ApiException for a permission without property");
    assertEquals(ApiException.APIEX_BAD_REQUEST, exception.getMessage());
    assertTrue(
        exception.getCause() instanceof HttpClientErrorException,
        "Expected HttpClientErrorException as cause, but got: " + exception.getCause());
    assertTrue(
        exception.getCause().getMessage().contains("Invalid permission"),
        "Expected error message to contain 'Invalid permission', but got: "
            + exception.getCause().getMessage());
  }
}
