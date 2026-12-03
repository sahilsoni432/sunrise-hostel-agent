package com.sunrisehostel.concierge.web;

import java.util.List;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.session.ChatResult;
import com.sunrisehostel.concierge.session.ConciergeService;
import com.sunrisehostel.concierge.session.ConciergeSession;
import com.sunrisehostel.concierge.session.GuestDirectory;
import com.sunrisehostel.concierge.session.GuestSummary;
import com.sunrisehostel.concierge.session.UnknownGuestException;
import com.sunrisehostel.concierge.trace.SessionTrace;
import com.sunrisehostel.concierge.trace.TraceEvent;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ConciergeController {

    static final String SESSION_ATTRIBUTE = "sunriseHostelConciergeSession";

    private final ConciergeService conciergeService;
    private final GuestDirectory guestDirectory;

    public ConciergeController(ConciergeService conciergeService, GuestDirectory guestDirectory) {
        this.conciergeService = conciergeService;
        this.guestDirectory = guestDirectory;
    }

    @GetMapping("/guests")
    public List<GuestOption> guests() {
        return guestDirectory.guests().stream()
                .map(guest -> new GuestOption(guest.id(), guest.name(), guest.room()))
                .toList();
    }

    @PostMapping("/login")
    public GuestSession login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        HttpSession existingSession = request.getSession(false);
        if (existingSession != null) {
            existingSession.invalidate();
        }

        ConciergeSession conciergeSession = conciergeService.start(body.guestId());
        HttpSession session = request.getSession(true);
        session.setAttribute(SESSION_ATTRIBUTE, conciergeSession);
        return guestSession(conciergeSession.guestContext());
    }

    @GetMapping("/session")
    public CurrentSession currentSession(HttpServletRequest request) {
        ConciergeSession conciergeSession = session(request);
        GuestSession guest = guestSession(conciergeSession.guestContext());
        return new CurrentSession(
                guest.guestId(),
                guest.name(),
                guest.room(),
                pendingApprovalSummary(conciergeSession.pendingApproval()));
    }

    @GetMapping("/trace")
    public TraceResponse trace(HttpServletRequest request) {
        SessionTrace trace = session(request).trace();
        return new TraceResponse(trace.fileName(), trace.events());
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest body, HttpServletRequest request) {
        return chatResponse(conciergeService.chat(session(request), body.message()));
    }

    @PostMapping("/approvals/{approvalId}")
    public ChatResponse decide(
            @PathVariable("approvalId") String approvalId,
            @Valid @RequestBody ApprovalRequest body,
            HttpServletRequest request) {
        return chatResponse(conciergeService.decide(session(request), approvalId, body.approved()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        session(request);
        request.getSession(false).invalidate();
        return ResponseEntity.noContent().build();
    }

    private ConciergeSession session(HttpServletRequest request) {
        HttpSession httpSession = request.getSession(false);
        if (httpSession == null) {
            throw new SessionRequiredException();
        }
        Object value = httpSession.getAttribute(SESSION_ATTRIBUTE);
        if (!(value instanceof ConciergeSession conciergeSession)) {
            throw new SessionRequiredException();
        }
        return conciergeSession;
    }

    private GuestSession guestSession(GuestContext guestContext) {
        GuestSummary guest = guestDirectory.find(guestContext.guestId())
                .orElseThrow(() -> new UnknownGuestException(guestContext.guestId()));
        return new GuestSession(guest.id(), guest.name(), guest.room());
    }

    private static ChatResponse chatResponse(ChatResult result) {
        return new ChatResponse(
                result.reply(),
                pendingApprovalSummary(result.pendingApproval()),
                result.stoppedByStepLimit(),
                result.stepsUsed(),
                result.trace());
    }

    private static PendingApprovalSummary pendingApprovalSummary(PendingApproval approval) {
        return approval == null
                ? null
                : new PendingApprovalSummary(approval.approvalId(), approval.summary(), approval.toolName());
    }

    public record GuestOption(String id, String name, int room) {
    }

    public record GuestSession(String guestId, String name, int room) {
    }

    public record LoginRequest(@NotBlank(message = "Please choose a guest.") String guestId) {
    }

    public record ChatRequest(@NotBlank(message = "Please type a message.") String message) {
    }

    public record ApprovalRequest(
            @NotNull(message = "Please choose Approve or Reject.") Boolean approved) {
    }

    public record CurrentSession(
            String guestId,
            String name,
            int room,
            PendingApprovalSummary pendingApproval) {
    }

    public record PendingApprovalSummary(String approvalId, String summary, String toolName) {
    }

    public record ChatResponse(
            String reply,
            PendingApprovalSummary pendingApproval,
            boolean stoppedByStepLimit,
            int stepsUsed,
            List<TraceEvent> trace) {
    }

    public record TraceResponse(String file, List<TraceEvent> events) {
    }
}
