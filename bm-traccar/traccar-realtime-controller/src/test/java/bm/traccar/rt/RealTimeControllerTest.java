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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import bm.traccar.api.Api;
import bm.traccar.generated.model.dto.User;
import bm.traccar.ws.WebSocketRoute;
import java.util.List;
import org.junit.jupiter.api.Test;

class RealTimeControllerTest {

  @Test
  void loginAndInitializeDoesNotAuthenticateWhenWebSocketHandshakeFails() throws Exception {
    Api api = mock(Api.class);
    Api.Session session = mock(Api.Session.class);
    Api.Users users = mock(Api.Users.class);
    Api.Devices devices = mock(Api.Devices.class);
    WebSocketRoute websocket = mock(WebSocketRoute.class);
    when(api.getSessionApi()).thenReturn(session);
    when(api.getUsersApi()).thenReturn(users);
    when(api.getDevicesApi()).thenReturn(devices);
    when(session.getSessionUser()).thenReturn(user("controller@example.com", "secret"));
    when(users.getUsers(null, null, null, null)).thenReturn(List.of());
    when(devices.getDevices()).thenReturn(List.of());
    doThrow(new IllegalStateException("handshake failure"))
        .when(websocket)
        .loginWebSocket(any(User.class));

    RealTimeController controller = new RealTimeController(new RealTimeManager(), api, websocket);

    assertFalse(controller.loginAndInitialize(user("controller@example.com", "secret")));
    assertFalse(controller.isAuthenticated());
    assertTrue(controller.getAllUsers().isEmpty());
    assertTrue(controller.getAllDevices().isEmpty());
    verify(api).setBasicAuth(null, null);
    verify(websocket, org.mockito.Mockito.atLeastOnce()).stopWebSocket();
  }

  private static User user(String email, String password) {
    User user = new User();
    user.setEmail(email);
    user.setPassword(password);
    return user;
  }
}
