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
package bm.traccar.api.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import bm.traccar.api.ApiService;
import bm.traccar.invoke.ApiClient;
import bm.traccar.invoke.auth.HttpBearerAuth;
import org.junit.jupiter.api.Test;

class ApiServiceTest {

  @Test
  void getAuthenticationMasksBearerToken() {
    ApiClient apiClient = mock(ApiClient.class);
    HttpBearerAuth bearerAuth = mock(HttpBearerAuth.class);
    when(apiClient.getAuthentication("ApiKey")).thenReturn(bearerAuth);
    when(bearerAuth.getBearerToken()).thenReturn("very-secret-token");

    ApiService service = new ApiService(apiClient, null, null, null, null, null);

    assertEquals("ApiKey.BearerToken=*****", service.getAuthentication());
  }
}
