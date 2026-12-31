package rs.hexatech.ops.web;

import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import rs.hexatech.ops.actions.DockerActionService;
import rs.hexatech.ops.auth.SessionStore;
import rs.hexatech.ops.config.OpsConfig;
import rs.hexatech.ops.monitor.ServiceFeedback;
import rs.hexatech.ops.monitor.ServiceMonitor;
import rs.hexatech.ops.monitor.ServiceRecent;
import rs.hexatech.ops.monitor.ServiceStatus;
import rs.hexatech.ops.monitor.WatchdogLogService;
import rs.hexatech.ops.registry.ManagedService;
import rs.hexatech.ops.registry.ServiceRegistry;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

@Path("/")
public class DashboardResource {

    private final SessionStore sessionStore;
    private final ServiceMonitor serviceMonitor;
    private final ServiceRegistry serviceRegistry;
    private final DockerActionService dockerActionService;
    private final WatchdogLogService watchdogLogService;
    private final OpsConfig opsConfig;

    public DashboardResource(
            SessionStore sessionStore,
            ServiceMonitor serviceMonitor,
            ServiceRegistry serviceRegistry,
            DockerActionService dockerActionService,
            WatchdogLogService watchdogLogService,
            OpsConfig opsConfig
    ) {
        this.sessionStore = sessionStore;
        this.serviceMonitor = serviceMonitor;
        this.serviceRegistry = serviceRegistry;
        this.dockerActionService = dockerActionService;
        this.watchdogLogService = watchdogLogService;
        this.opsConfig = opsConfig;
    }

    @CheckedTemplate
    public static class Templates {
        public static native TemplateInstance login(String error);

        public static native TemplateInstance dashboard(
                String username,
                List<ServiceStatus> services,
                int upCount,
                int total,
                String flash,
                boolean flashOk,
                String deployRoot
        );

        public static native TemplateInstance feedback(
                String username,
                List<ServiceFeedback> groups,
                int totalItems
        );

        public static native TemplateInstance recent(
                String username,
                List<ServiceRecent> groups,
                int totalItems
        );

        public static native TemplateInstance watchdog(
                String username,
                WatchdogLogService.WatchdogLogView log
        );
    }

    @GET
    @Produces(MediaType.TEXT_HTML)
    public Response home(
            @CookieParam(SessionStore.COOKIE_NAME) String sessionId,
            @QueryParam("msg") String msg,
            @QueryParam("ok") String ok
    ) {
        Optional<SessionStore.Session> session = sessionStore.getValid(sessionId);
        if (session.isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        List<ServiceStatus> services = serviceMonitor.collect();
        long up = services.stream().filter(ServiceStatus::up).count();
        boolean flashOk = ok == null || !"0".equals(ok);
        return Response.ok(Templates.dashboard(
                session.get().username(),
                services,
                (int) up,
                services.size(),
                msg,
                flashOk,
                opsConfig.deployRoot()
        )).build();
    }

    @GET
    @Path("/feedback")
    @Produces(MediaType.TEXT_HTML)
    public Response feedback(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        Optional<SessionStore.Session> session = sessionStore.getValid(sessionId);
        if (session.isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        List<ServiceFeedback> groups = serviceMonitor.collectFeedback();
        int totalItems = groups.stream().mapToInt(ServiceFeedback::size).sum();
        return Response.ok(Templates.feedback(session.get().username(), groups, totalItems)).build();
    }

    @GET
    @Path("/recent")
    @Produces(MediaType.TEXT_HTML)
    public Response recent(@CookieParam(SessionStore.COOKIE_NAME) String sessionId) {
        Optional<SessionStore.Session> session = sessionStore.getValid(sessionId);
        if (session.isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        List<ServiceRecent> groups = serviceMonitor.collectRecent();
        int totalItems = groups.stream().mapToInt(ServiceRecent::size).sum();
        return Response.ok(Templates.recent(session.get().username(), groups, totalItems)).build();
    }

    @GET
    @Path("/watchdog")
    @Produces(MediaType.TEXT_HTML)
    public Response watchdog(
            @CookieParam(SessionStore.COOKIE_NAME) String sessionId,
            @QueryParam("lines") Integer lines
    ) {
        Optional<SessionStore.Session> session = sessionStore.getValid(sessionId);
        if (session.isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        int n = lines == null ? 150 : lines;
        return Response.ok(Templates.watchdog(session.get().username(), watchdogLogService.readTail(n))).build();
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
        String sid = sessionStore.createSession(username);
        int maxAge = opsConfig.admin().sessionTtlHours() * 3600;
        NewCookie cookie = new NewCookie.Builder(SessionStore.COOKIE_NAME)
                .value(sid)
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

    @POST
    @Path("/services/{id}/start")
    public Response start(@CookieParam(SessionStore.COOKIE_NAME) String sessionId, @PathParam("id") String id) {
        return runAction(sessionId, id, dockerActionService::start);
    }

    @POST
    @Path("/services/{id}/stop")
    public Response stop(@CookieParam(SessionStore.COOKIE_NAME) String sessionId, @PathParam("id") String id) {
        return runAction(sessionId, id, dockerActionService::stop);
    }

    @POST
    @Path("/services/{id}/restart")
    public Response restart(@CookieParam(SessionStore.COOKIE_NAME) String sessionId, @PathParam("id") String id) {
        return runAction(sessionId, id, dockerActionService::restart);
    }

    @POST
    @Path("/services/{id}/deploy")
    public Response deploy(@CookieParam(SessionStore.COOKIE_NAME) String sessionId, @PathParam("id") String id) {
        return runAction(sessionId, id, dockerActionService::deploy);
    }

    @POST
    @Path("/services")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response addService(
            @CookieParam(SessionStore.COOKIE_NAME) String sessionId,
            @FormParam("id") String id,
            @FormParam("name") String name,
            @FormParam("gitUrl") String gitUrl,
            @FormParam("deployPath") String deployPath,
            @FormParam("composeProject") String composeProject,
            @FormParam("healthUrl") String healthUrl,
            @FormParam("statsUrl") String statsUrl,
            @FormParam("adminKey") String adminKey,
            @FormParam("cloneNow") String cloneNow
    ) {
        if (sessionStore.getValid(sessionId).isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        try {
            ManagedService service = new ManagedService();
            service.id = id;
            service.name = name;
            service.gitUrl = gitUrl;
            service.deployPath = deployPath;
            service.composeProject = composeProject;
            service.healthUrl = healthUrl;
            service.statsUrl = statsUrl;
            service.adminKey = adminKey;
            ManagedService saved = serviceRegistry.add(service);

            StringBuilder msg = new StringBuilder("Added service ").append(saved.id);
            if ("on".equalsIgnoreCase(cloneNow) || "true".equalsIgnoreCase(cloneNow)) {
                DockerActionService.ActionResult clone = dockerActionService.cloneOnly(saved);
                msg.append('\n').append(clone.output());
                return redirectFlash(clone.ok(), msg.toString());
            }
            return redirectFlash(true, msg + " (saved to data/services.json)");
        } catch (Exception e) {
            return redirectFlash(false, e.getMessage());
        }
    }

    @POST
    @Path("/services/{id}/delete")
    public Response deleteService(
            @CookieParam(SessionStore.COOKIE_NAME) String sessionId,
            @PathParam("id") String id
    ) {
        if (sessionStore.getValid(sessionId).isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        serviceRegistry.remove(id);
        return redirectFlash(true, "Removed " + id + " from registry (containers not deleted)");
    }

    private Response runAction(
            String sessionId,
            String id,
            java.util.function.Function<ManagedService, DockerActionService.ActionResult> action
    ) {
        if (sessionStore.getValid(sessionId).isEmpty()) {
            return Response.seeOther(URI.create("/login")).build();
        }
        Optional<ManagedService> service = serviceRegistry.find(id);
        if (service.isEmpty()) {
            return redirectFlash(false, "Unknown service: " + id);
        }
        try {
            DockerActionService.ActionResult result = action.apply(service.get());
            return redirectFlash(result.ok(), result.output());
        } catch (Exception e) {
            return redirectFlash(false, e.getMessage());
        }
    }

    private Response redirectFlash(boolean ok, String message) {
        String encoded = URLEncoder.encode(message == null ? "" : message, StandardCharsets.UTF_8);
        return Response.seeOther(URI.create("/?ok=" + (ok ? "1" : "0") + "&msg=" + encoded)).build();
    }
}
