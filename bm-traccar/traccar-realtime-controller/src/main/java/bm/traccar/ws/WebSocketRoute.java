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

import bm.traccar.generated.model.dto.User;
import bm.traccar.ws.entities.DeviceProcessor;
import bm.traccar.ws.entities.PositionProcessor;
import com.fasterxml.jackson.core.JsonParseException;
import io.vertx.core.http.WebSocketClientOptions;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import org.apache.camel.Endpoint;
import org.apache.camel.Exchange;
import org.apache.camel.LoggingLevel;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.vertx.websocket.VertxWebsocketEndpoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Camel Route to connect to Traccar WebSocket API using the vertx-websocket component. <br>
 * The Route is subdivided into three steps: <br>
 * 1. http to Traccar API to obtain a JSESSIONID cookie. <br>
 * 2. Connect to the Traccar WebSocket with JSESSIONID. <br>
 * 3. Processes incoming WebSocket messages. <br>
 */
@Component
public class WebSocketRoute extends RouteBuilder {
  private static final String WEBSOCKET_ROUTE_ID = "traccar-ws-dynamic-route";

  private final String host;
  private final SessionManager sessionManager;
  private final int connectTimeoutMillis;
  protected final ProducerTemplate producer;
  private Endpoint activeEndpoint;

  public WebSocketRoute(
      @Value("${traccar.host}") String host,
      SessionManager sessionManager,
      ProducerTemplate producer,
      @Value("${traccar.websocket.connect-timeout:5000}") int connectTimeoutMillis) {
    if (connectTimeoutMillis < 1) {
      throw new IllegalArgumentException("traccar.websocket.connect-timeout must be positive");
    }
    this.host = host;
    this.sessionManager = sessionManager;
    this.producer = producer;
    this.connectTimeoutMillis = connectTimeoutMillis;
  }

  /** Authenticates and installs a WebSocket route after the bounded handshake succeeds. */
  public synchronized void loginWebSocket(User websocketUser) throws Exception {
    if (websocketUser == null
        || websocketUser.getEmail() == null
        || websocketUser.getPassword() == null) {
      throw new IllegalArgumentException("WebSocket login requires an email and password");
    }
    deriveWsFromUrl(host);
    stopWebSocket();
    Exchange ex = getContext().getEndpoint("direct:traccarLogin").createExchange();
    ex.getIn().setHeader("email", websocketUser.getEmail());
    ex.getIn().setHeader("password", websocketUser.getPassword());
    producer.send("direct:traccarLogin", ex);
    if (ex.getException() != null) {
      throw new IllegalStateException(
          "Traccar login or WebSocket handshake failed", ex.getException());
    }
  }

  /** Removes the dynamic connection and its in-memory session cookie. */
  public synchronized void stopWebSocket() throws Exception {
    if (getContext().getRoute(WEBSOCKET_ROUTE_ID) != null) {
      getContext().getRouteController().stopRoute(WEBSOCKET_ROUTE_ID);
      getContext().removeRoute(WEBSOCKET_ROUTE_ID);
    }
    if (activeEndpoint != null) {
      activeEndpoint.stop();
      getContext().removeEndpoint(activeEndpoint);
      activeEndpoint = null;
    }
    sessionManager.setJsessionidCookie(null);
  }

  // TODO auto restart/retry/trigger after disconnect: traccar.websocket.refresh

  @Override
  public void configure() throws Exception {

    onException(JsonParseException.class)
        .handled(true)
        .log(LoggingLevel.WARN, "Invalid JSON ignored: ${exception.message}");

    // internal Exception
    configureLoginAndConnectRoute();

    // CBR for WebSocket messages ---
    from("direct:start-websocket-connection")
        .routeId("process-websocket-message-route")
        .log(LoggingLevel.DEBUG, "Process WebSocket raw  message: ${body}")
        .unmarshal() // convert body to ..
        .json() // .. ArrayList with LinkedHashMap Map<String, Object>
        // else JsonParseException
        .process(
            // compute whether body should be considered empty
            ex -> {
              ex.getIn().setHeader("bm.emptyBody", isEmptyPayload(ex.getIn().getBody()));
            })
        .log(LoggingLevel.DEBUG, "process json message: ${body}")
        .choice()
        // ===== JSON parsing

        // ===== empty message: use computed header
        .when(header("bm.emptyBody").isEqualTo(true))
        // can be used as heartbeat !
        .log(LoggingLevel.DEBUG, "Empty message ignored: ${body}")

        // ===== devices
        .when(simple("${body[devices]} != null"))
        .log(LoggingLevel.DEBUG, "devices message received: ${body}")
        .setBody(simple("${body[devices]}"))
        .bean(DeviceProcessor.class)

        // ===== positions
        .when(simple("${body[positions]} != null"))
        .log(LoggingLevel.DEBUG, "positions message received: ${body}")
        .setBody(simple("${body[positions]}"))
        .bean(PositionProcessor.class)

        // ===== unknown/unimplemented message
        .otherwise()
        .log(LoggingLevel.WARN, "Unknown or Unimplemented WebSocket message ignored: ${body}")
        .end(); // of choice
  }

  // maybe we'll split this route in two
  // with optional Login via Api to obtain JSESSIONID cookie
  private void configureLoginAndConnectRoute() {
    from("direct:traccarLogin")
        .routeId("traccar-login-route")
        .setHeader(Exchange.HTTP_METHOD, constant("POST"))
        .setHeader(Exchange.CONTENT_TYPE, constant("application/x-www-form-urlencoded"))
        .setBody(
            exchange ->
                "email="
                    + encodeFormField(exchange.getIn().getHeader("email", String.class))
                    + "&password="
                    + encodeFormField(exchange.getIn().getHeader("password", String.class)))
        .toD(host + "/api/session")
        .process(
            // set websocketUser member ?
            // can deviate from controllerUser if switchAndInitialize() is used
            exchange -> {
              String jsessionId = extractJsessionId(exchange.getIn().getHeader("Set-Cookie"));
              if (jsessionId == null) {
                throw new IllegalStateException(
                    "Traccar login response did not contain a JSESSIONID cookie");
              }
              sessionManager.setJsessionidCookie(jsessionId);

              String websocketUrl = deriveWsFromUrl(host);
              String endpointUri = "vertx-websocket:" + websocketUrl + "?consumeAsClient=true";
              Endpoint endpoint = getContext().getEndpoint(endpointUri);
              activeEndpoint = endpoint;
              VertxWebsocketEndpoint websocketEndpoint = (VertxWebsocketEndpoint) endpoint;
              websocketEndpoint
                  .getConfiguration()
                  .setHandshakeHeaders(Map.of("Cookie", "JSESSIONID=" + jsessionId));
              websocketEndpoint
                  .getConfiguration()
                  .setClientOptions(
                      new WebSocketClientOptions().setConnectTimeout(connectTimeoutMillis));

              getContext()
                  .addRoutes(
                      new RouteBuilder() {
                        @Override
                        public void configure() {
                          from(endpoint)
                              .routeId(WEBSOCKET_ROUTE_ID)
                              .log(LoggingLevel.DEBUG, "Received Traccar WebSocket update: ${body}")
                              .to("direct:start-websocket-connection");
                        }
                      });
            })
        .end();
  }

  /** Construct the WebSocket URL from the base Traccar URL without embedding session data. */
  static String deriveWsFromUrl(String traccarUrl) throws URISyntaxException {
    URI httpUri;
    try {
      httpUri = new URI(traccarUrl);
    } catch (URISyntaxException e) {
      throw new URISyntaxException("traccar.host", "Invalid Traccar base URL");
    }
    if (httpUri.getHost() == null
        || httpUri.getRawUserInfo() != null
        || httpUri.getQuery() != null
        || httpUri.getFragment() != null
        || !("http".equalsIgnoreCase(httpUri.getScheme())
            || "https".equalsIgnoreCase(httpUri.getScheme()))) {
      throw new URISyntaxException("traccar.host", "Expected an http(s) Traccar base URL");
    }
    URI websocketUri =
        new URI(
            "https".equalsIgnoreCase(httpUri.getScheme()) ? "wss" : "ws",
            null,
            httpUri.getHost(),
            httpUri.getPort(),
            "/api/socket",
            null,
            null);
    return websocketUri.toASCIIString();
  }

  static String encodeFormField(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  static String extractJsessionId(Object setCookieHeader) {
    if (setCookieHeader instanceof Iterable<?> headers) {
      for (Object header : headers) {
        String cookie = extractJsessionIdFromHeader(header);
        if (cookie != null) return cookie;
      }
      return null;
    }
    if (setCookieHeader instanceof Object[] headers) {
      for (Object header : headers) {
        String cookie = extractJsessionIdFromHeader(header);
        if (cookie != null) return cookie;
      }
      return null;
    }
    return extractJsessionIdFromHeader(setCookieHeader);
  }

  private static String extractJsessionIdFromHeader(Object header) {
    if (!(header instanceof String value)) return null;
    for (String attribute : value.split(";")) {
      String cookie = attribute.trim();
      int separator = cookie.indexOf('=');
      if (separator > 0 && "JSESSIONID".equals(cookie.substring(0, separator).trim())) {
        String sessionId = cookie.substring(separator + 1).trim();
        return sessionId.isEmpty() ? null : sessionId;
      }
    }
    return null;
  }

  /** Helper used by route processor to determine if a payload is "empty". */
  // {}, {positions=[]} considered empty.
  private static boolean isEmptyPayload(Object body) {
    if (body == null) return true;
    if (body instanceof String) return ((String) body).trim().isEmpty();
    if (body instanceof Collection) return ((Collection<?>) body).isEmpty();
    if (body.getClass().isArray()) return Arrays.asList((Object[]) body).isEmpty();
    if (body instanceof Map) {
      Map<?, ?> map = (Map<?, ?>) body;
      if (map.isEmpty()) return true;
      // consider map empty if all values are empty (recursively)
      for (Object v : map.values()) {
        if (v == null) continue;
        if (!isEmptyPayload(v)) return false;
      }
      return true;
    }
    return false;
  }
}
