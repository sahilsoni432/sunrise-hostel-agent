package com.sunrisehostel.concierge.web;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.session.ApprovalNotFoundException;
import com.sunrisehostel.concierge.session.ChatResult;
import com.sunrisehostel.concierge.session.ConciergeService;
import com.sunrisehostel.concierge.session.ConciergeSession;
import com.sunrisehostel.concierge.session.GuestDirectory;
import com.sunrisehostel.concierge.session.GuestSummary;
import com.sunrisehostel.concierge.session.UnknownGuestException;
import com.sunrisehostel.concierge.trace.SessionTrace;
import com.sunrisehostel.concierge.trace.TraceEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(ConciergeController.class)
class ConciergeControllerTest {

    private static final String GUEST_ID = "G1";
    private static final GuestSummary GUEST = new GuestSummary(GUEST_ID, "Aarav Sharma", 305);

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ConciergeService conciergeService;

    @MockitoBean
    private GuestDirectory guestDirectory;

    @BeforeEach
    void setUp() {
        when(guestDirectory.guests()).thenReturn(List.of(GUEST));
        when(guestDirectory.find(GUEST_ID)).thenReturn(Optional.of(GUEST));
    }

    @Test
    void listsGuestsForLogin() throws Exception {
        mockMvc.perform(get("/api/guests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(GUEST_ID))
                .andExpect(jsonPath("$[0].name").value("Aarav Sharma"))
                .andExpect(jsonPath("$[0].room").value(305));
    }

    @Test
    void unknownGuestLoginReturnsBadRequest() throws Exception {
        when(conciergeService.start("missing")).thenThrow(new UnknownGuestException("missing"));

        mockMvc.perform(post("/api/login").contentType("application/json")
                        .content("{\"guestId\":\"missing\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Unknown guest."));
    }

    @Test
    void blankGuestIdReturnsFriendlyValidationMessage() throws Exception {
        mockMvc.perform(post("/api/login").contentType("application/json")
                        .content("{\"guestId\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Please choose a guest."));
    }

    @Test
    void chatWithoutLoginReturnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/chat").contentType("application/json")
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Please log in first."));
    }

    @Test
    void logsInThenChatsWithoutExposingApprovalArguments() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.start(GUEST_ID)).thenReturn(session);
        when(conciergeService.chat(eq(session), eq("Hello")))
                .thenReturn(new ChatResult(
                        "Welcome!",
                        null,
                        false,
                        2,
                        List.of(new TraceEvent(
                                "2026-12-03T15:04:05+05:30",
                                1,
                                "final_reply",
                                Map.of("text", "Welcome!")))));
        MockHttpSession httpSession = login();

        mockMvc.perform(post("/api/chat").session(httpSession).contentType("application/json")
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value("Welcome!"))
                .andExpect(jsonPath("$.stepsUsed").value(2))
                .andExpect(jsonPath("$.trace[0].type").value("final_reply"))
                .andExpect(jsonPath("$.argumentsJson").doesNotExist());
    }

    @Test
    void returnsOnlySafePendingApprovalFields() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.chat(eq(session), eq("Check me in")))
                .thenReturn(new ChatResult(
                        null,
                        new PendingApproval(
                                "tool-call-secret",
                                "booking_request_checkin",
                                "{\"requested_time\":\"2026-12-03T08:00:00\"}",
                                "approval-1",
                                "Check in at 8 AM"),
                        false,
                        1));
        MockHttpSession httpSession = sessionHttp(session);

        mockMvc.perform(post("/api/chat").session(httpSession).contentType("application/json")
                        .content("{\"message\":\"Check me in\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingApproval.approvalId").value("approval-1"))
                .andExpect(jsonPath("$.pendingApproval.summary").value("Check in at 8 AM"))
                .andExpect(jsonPath("$.pendingApproval.toolName").value("booking_request_checkin"))
                .andExpect(jsonPath("$.pendingApproval.argumentsJson").doesNotExist())
                .andExpect(jsonPath("$.pendingApproval.toolCallId").doesNotExist());
    }

    @Test
    void unknownApprovalReturnsNotFound() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.decide(session, "stale", true))
                .thenThrow(new ApprovalNotFoundException("stale"));

        mockMvc.perform(post("/api/approvals/stale").session(sessionHttp(session))
                        .contentType("application/json").content("{\"approved\":true}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("This approval is no longer valid."));
    }

    @Test
    void missingApprovalDecisionReturnsFriendlyValidationMessage() throws Exception {
        mockMvc.perform(post("/api/approvals/approval-1").session(sessionHttp(session()))
                        .contentType("application/json").content("{\"approved\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Please choose Approve or Reject."));
    }

    @Test
    void blankMessageReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/chat").session(sessionHttp(session()))
                        .contentType("application/json").content("{\"message\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Please type a message."));
    }

    @Test
    void malformedJsonReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/chat").contentType("application/json").content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid request body."));
    }

    @Test
    void unsupportedContentTypeReturns415() throws Exception {
        mockMvc.perform(post("/api/chat").contentType("text/plain").content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("Please send JSON."));
    }

    @Test
    void unsupportedMethodReturns405() throws Exception {
        mockMvc.perform(get("/api/chat"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error").value("Method not allowed."));
    }

    @Test
    void unknownApiPathReturns404() throws Exception {
        mockMvc.perform(get("/api/not-a-route"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Not found."));
    }

    @Test
    void sessionResponseIncludesPendingApproval() throws Exception {
        ConciergeSession session = session();
        when(session.pendingApproval()).thenReturn(new PendingApproval(
                "private-call-id",
                "booking_request_checkout",
                "{\"requested_time\":\"2026-12-05T07:00:00\"}",
                "approval-2",
                "Check out at 7 AM"));

        mockMvc.perform(get("/api/session").session(sessionHttp(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestId").value(GUEST_ID))
                .andExpect(jsonPath("$.pendingApproval.approvalId").value("approval-2"))
                .andExpect(jsonPath("$.pendingApproval.summary").value("Check out at 7 AM"))
                .andExpect(jsonPath("$.pendingApproval.toolName").value("booking_request_checkout"))
                .andExpect(jsonPath("$.pendingApproval.argumentsJson").doesNotExist())
                .andExpect(jsonPath("$.pendingApproval.toolCallId").doesNotExist());
    }

    @Test
    void traceEndpointRequiresLogin() throws Exception {
        mockMvc.perform(get("/api/trace"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Please log in first."));
    }

    @Test
    void traceEndpointReturnsFileNameAndEventsForSession() throws Exception {
        ConciergeSession session = session();
        SessionTrace trace = org.mockito.Mockito.mock(SessionTrace.class);
        when(session.trace()).thenReturn(trace);
        when(trace.fileName()).thenReturn("20261203-150405-G1-12345678.jsonl");
        when(trace.events()).thenReturn(List.of(
                new TraceEvent("2026-12-03T15:04:05+05:30", 1, "user_message", Map.of("text", "Hello"))));

        mockMvc.perform(get("/api/trace").session(sessionHttp(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.file").value("20261203-150405-G1-12345678.jsonl"))
                .andExpect(jsonPath("$.events[0].type").value("user_message"))
                .andExpect(jsonPath("$.events[0].data.text").value("Hello"));
    }

    @Test
    void unexpectedExceptionReturnsGenericErrorOnly() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.chat(eq(session), eq("Hello"))).thenThrow(new IllegalStateException("secret"));

        mockMvc.perform(post("/api/chat").session(sessionHttp(session)).contentType("application/json")
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Something went wrong. Please try again."))
                .andExpect(result -> org.assertj.core.api.Assertions.assertThat(
                        result.getResponse().getContentAsString()).doesNotContain("Exception", "secret"));
    }

    @Test
    void illegalArgumentExceptionUsesGenericServerError() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.chat(eq(session), eq("Hello"))).thenThrow(new IllegalArgumentException("secret"));

        mockMvc.perform(post("/api/chat").session(sessionHttp(session)).contentType("application/json")
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Something went wrong. Please try again."));
    }

    @Test
    void logoutInvalidatesSessionAndNextChatRequiresLogin() throws Exception {
        MockHttpSession httpSession = sessionHttp(session());

        mockMvc.perform(post("/api/logout").session(httpSession))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/chat").contentType("application/json")
                        .content("{\"message\":\"Hello\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginReplacesTheExistingSessionId() throws Exception {
        ConciergeSession session = session();
        when(conciergeService.start(GUEST_ID)).thenReturn(session);
        MockHttpSession oldSession = login();

        MvcResult result = mockMvc.perform(post("/api/login").session(oldSession)
                        .contentType("application/json").content("{\"guestId\":\"G1\"}"))
                .andExpect(status().isOk())
                .andReturn();

        MockHttpSession newSession = (MockHttpSession) result.getRequest().getSession(false);
        org.assertj.core.api.Assertions.assertThat(newSession).isNotNull();
        org.assertj.core.api.Assertions.assertThat(newSession.getId()).isNotEqualTo(oldSession.getId());
    }

    private MockHttpSession login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/login").contentType("application/json")
                        .content("{\"guestId\":\"G1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guestId").value(GUEST_ID))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private static MockHttpSession sessionHttp(ConciergeSession session) {
        MockHttpSession httpSession = new MockHttpSession();
        httpSession.setAttribute(ConciergeController.SESSION_ATTRIBUTE, session);
        return httpSession;
    }

    private static ConciergeSession session() {
        ConciergeSession session = org.mockito.Mockito.mock(ConciergeSession.class);
        when(session.guestContext()).thenReturn(new GuestContext(GUEST_ID, 305));
        return session;
    }
}
