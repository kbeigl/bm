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
package bm.traccar.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URISyntaxException;
import java.util.List;
import org.junit.jupiter.api.Test;

class WebSocketRouteTest {

  @Test
  void encodeFormFieldEscapesCredentialsForFormBody() {
    assertEquals(
        "name%2Btag%40example.com", WebSocketRoute.encodeFormField("name+tag@example.com"));
    assertEquals("p%26ss%3Dword+one", WebSocketRoute.encodeFormField("p&ss=word one"));
  }

  @Test
  void extractJsessionIdFindsSessionCookieAmongMultipleHeaders() {
    assertEquals(
        "node0abc=def",
        WebSocketRoute.extractJsessionId(
            List.of("OTHER=value; Path=/", "JSESSIONID=node0abc=def; Path=/; HttpOnly")));
    assertNull(WebSocketRoute.extractJsessionId(List.of("NOTJSESSIONID=value; Path=/")));
  }

  @Test
  void deriveWsUrlDoesNotIncludeCredentialsOrSessionData() throws Exception {
    String url = WebSocketRoute.deriveWsFromUrl("https://traccar.example:8443");
    assertEquals("wss://traccar.example:8443/api/socket", url);
    assertTrue(!url.contains("JSESSIONID"));
  }

  @Test
  void deriveWsUrlRejectsEmbeddedCredentialsAndQueryParameters() {
    URISyntaxException invalidHost =
        assertThrows(
            URISyntaxException.class,
            () -> WebSocketRoute.deriveWsFromUrl("https://user:password@traccar.example"));
    assertEquals("traccar.host", invalidHost.getInput());
    assertThrows(
        URISyntaxException.class,
        () -> WebSocketRoute.deriveWsFromUrl("https://traccar.example?token=secret"));
  }
}
