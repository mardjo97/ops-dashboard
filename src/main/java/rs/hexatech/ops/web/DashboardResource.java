package rs.hexatech.ops.web;

import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import rs.hexatech.ops.auth.SessionStore;
import rs.hexatech.ops.config.OpsConfig;
import rs.hexatech.ops.monitor.ServiceMonitor;
import rs.hexatech.ops.monitor.ServiceStatus;

import java.net.URI;
import java.util.List;

@Path("/")
public class DashboardResource {

    private final SessionStore sessionStore;
    private final ServiceMonitor serviceMonitor;
    private final OpsConfig opsConfig;

    public DashboardResource(SessionStore sessionStore, ServiceMonitor serviceMonitor, OpsConfig opsConfig) {
        this.sessionStore = sessionStore;
        this.serviceMonitor = serviceMonitor;
        this.opsConfig = opsConfig;
    }

    @CheckedTemplate
    public static class Templates {
        public static native TemplateInstance login(String error);

        public static native TemplateInstance dashboard(String username, List<ServiceStatus> services, int upCount, int total);
    }

    @GET
    @Produces(MediaType.TEXT_HTML)
    public Response home(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        return sessionStore.getValid(sessionId)
                .map(session -> {
                    List<ServiceStatus> services = serviceMonitor.collect();
                    long up = services.stream().filter(ServiceStatus::up).count();
                    return Response.ok(Templates.dashboard(session.username(), services, (int) up, services.size())).build();
                })
                .orElseGet(() -> Response.seeOther(URI.create("/login")).build());
    }

    @GET
    @Path("/login")
    @Produces(MediaType.TEXT_HTML)
    public Response loginPage(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        if (sessionStore.getValid(sessionId).isPresent()) {
            return Response.seeOther(URI.create("/")).build();
        }
        return Response.ok(Templates.login(null)).build();
    }

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.TEXT_HTML)
    public Response login(@FormParam("username") String username, @FormParam("password") String password) {
        if (!sessionStore.authenticate(username, password)) {
            return Response.status(Response.Status.UNAUTHORIZED)
                    .entity(Templates.login("Invalid username or password"))
                    .build();
        }
        String sessionId = sessionStore.createSession(username);
        int maxAge = opsConfig.admin().sessionTtlHours() * 3600;
        NewCookie cookie = new NewCookie.Builder(SessionStore.COOKIE_NAME)
                .value(sessionId)
                .path("/")
                .maxAge(maxAge)
                .httpOnly(true)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.seeOther(URI.create("/")).cookie(cookie).build();
    }

    @POST
    @Path("/logout")
    public Response logout(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        sessionStore.invalidate(sessionId);
        NewCookie cleared = new NewCookie.Builder(SessionStore.COOKIE_NAME)
                .value("")
                .path("/")
                .maxAge(0)
                .httpOnly(true)
                .build();
        return Response.seeOther(URI.create("/login")).cookie(cleared).build();
    }

    @GET
    @Path("/api/status")
    @Produces(MediaType.APPLICATION_JSON)
    public Response apiStatus(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        if (sessionStore.getValid(sessionId).isEmpty()) {
            return Response.status(Response.Status.UNAUTHORIZED).entity(MapOf.error("unauthorized")).build();
        }
        return Response.ok(serviceMonitor.collect()).build();
    }

    private static final class MapOf {
        static java.util.Map<String, String> error(String message) {
            return java.util.Map.of("error", message);
        }
    }
}
