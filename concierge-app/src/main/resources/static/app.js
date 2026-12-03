const loginCard = document.querySelector("#login-card");
const loginForm = document.querySelector("#login-form");
const guestSelect = document.querySelector("#guest-select");
const concierge = document.querySelector("#concierge");
const sessionLabel = document.querySelector("#session-label");
const logoutButton = document.querySelector("#logout-button");
const chatForm = document.querySelector("#chat-form");
const messageInput = document.querySelector("#message-input");
const sendButton = document.querySelector("#send-button");
const chatMessages = document.querySelector("#chat-messages");
const thinking = document.querySelector("#thinking");
const systemMessages = document.querySelector("#system-messages");

let waiting = false;
let approvalOpen = false;

async function request(path, options = {}) {
    const response = await fetch(path, {
        ...options,
        headers: {
            "Content-Type": "application/json",
            ...(options.headers || {})
        }
    });

    if (response.status === 401) {
        showLogin();
        throw new Error("Please log in first.");
    }
    if (!response.ok) {
        let payload = {};
        try {
            payload = await response.json();
        } catch {
            payload = {};
        }
        const error = new Error(payload.error || "Something went wrong. Please try again.");
        error.status = response.status;
        throw error;
    }
    if (response.status === 204) {
        return null;
    }
    return response.json();
}

function showError(message) {
    const line = document.createElement("p");
    line.className = "system-line";
    line.textContent = message;
    systemMessages.append(line);
}

function clearErrors() {
    systemMessages.replaceChildren();
}

function showLogin() {
    loginCard.hidden = false;
    concierge.hidden = true;
    approvalOpen = false;
    setWaiting(false);
    updateChatControls();
}

function showConcierge(guest) {
    loginCard.hidden = true;
    concierge.hidden = false;
    sessionLabel.textContent = `Logged in as ${guest.name} · Room ${guest.room}`;
    if (chatMessages.childElementCount === 0) {
        const hint = document.createElement("p");
        hint.className = "welcome-hint";
        const firstName = guest.name.trim().split(/\s+/)[0];
        hint.textContent = `Hi ${firstName}! I can show your booking, or request check-in or checkout.`;
        chatMessages.append(hint);
    }
    updateChatControls();
    messageInput.focus();
}

function setWaiting(value) {
    waiting = value;
    thinking.hidden = !value;
    updateChatControls();
}

function updateChatControls() {
    messageInput.disabled = waiting || approvalOpen || concierge.hidden;
    sendButton.disabled = waiting || approvalOpen || concierge.hidden;
}

function scrollToLatest() {
    chatMessages.scrollTop = chatMessages.scrollHeight;
}

function addUserMessage(text) {
    const bubble = document.createElement("div");
    bubble.className = "message-bubble user-bubble";
    bubble.textContent = text;
    chatMessages.append(bubble);
    scrollToLatest();
}

function addAgentReply(response) {
    if (response.reply == null || response.reply === "") {
        return;
    }
    const wrapper = document.createElement("div");
    wrapper.className = "agent-reply";
    const bubble = document.createElement("div");
    bubble.className = "message-bubble agent-bubble";
    bubble.textContent = response.reply;
    wrapper.append(bubble);

    if (response.stoppedByStepLimit) {
        const badge = document.createElement("span");
        badge.className = "step-limit-badge";
        badge.textContent = `Step limit reached (${stepCount(response.stepsUsed)})`;
        wrapper.append(badge);
    }

    const steps = document.createElement("small");
    steps.className = "step-count";
    steps.textContent = stepCount(response.stepsUsed);
    wrapper.append(steps);
    chatMessages.append(wrapper);
    scrollToLatest();
}

function stepCount(count) {
    return `${count} ${count === 1 ? "step" : "steps"}`;
}

function addApprovalCard(approval) {
    approvalOpen = true;
    updateChatControls();

    const card = document.createElement("section");
    card.className = "approval-card";
    const title = document.createElement("h3");
    title.textContent = "Approval needed";
    const summary = document.createElement("p");
    summary.textContent = approval.summary;
    const tool = document.createElement("small");
    tool.className = "approval-tool";
    tool.textContent = approval.toolName;
    const actions = document.createElement("div");
    actions.className = "approval-actions";

    for (const [label, approved] of [["Approve", true], ["Reject", false]]) {
        const button = document.createElement("button");
        button.type = "button";
        button.textContent = label;
        if (!approved) {
            button.className = "secondary-button";
        }
        button.addEventListener("click", () => decideApproval(approval.approvalId, approved, card, actions));
        actions.append(button);
    }

    card.append(title, summary, tool, actions);
    chatMessages.append(card);
    scrollToLatest();
}

async function decideApproval(approvalId, approved, card, actions) {
    if (waiting) {
        return;
    }
    setWaiting(true);
    for (const button of actions.querySelectorAll("button")) {
        button.disabled = true;
    }
    try {
        const response = await request(`/api/approvals/${encodeURIComponent(approvalId)}`, {
            method: "POST",
            body: JSON.stringify({ approved })
        });
        const status = document.createElement("p");
        status.className = `approval-status ${approved ? "approval-status-approved" : "approval-status-rejected"}`;
        status.textContent = approved ? "Approved" : "Rejected";
        actions.replaceChildren(status);
        approvalOpen = false;
        addAgentReply(response);
        if (response.pendingApproval) {
            addApprovalCard(response.pendingApproval);
        }
    } catch (error) {
        showError(error.message);
        if (error.status === 404) {
            const status = document.createElement("p");
            status.className = "approval-status approval-status-invalid";
            status.textContent = "No longer valid";
            actions.replaceChildren(status);
            approvalOpen = false;
        } else if (concierge.hidden) {
            card.remove();
            approvalOpen = false;
        } else {
            for (const button of actions.querySelectorAll("button")) {
                button.disabled = false;
            }
        }
    } finally {
        setWaiting(false);
    }
    updateChatControls();
}

async function sendMessage(message) {
    if (waiting || approvalOpen || !message.trim()) {
        return;
    }
    clearErrors();
    addUserMessage(message);
    messageInput.value = "";
    setWaiting(true);
    try {
        const response = await request("/api/chat", {
            method: "POST",
            body: JSON.stringify({ message })
        });
        addAgentReply(response);
        if (response.pendingApproval) {
            addApprovalCard(response.pendingApproval);
        }
    } catch (error) {
        showError(error.message);
    } finally {
        setWaiting(false);
    }
}

loginForm.addEventListener("submit", async event => {
    event.preventDefault();
    clearErrors();
    try {
        const guest = await request("/api/login", {
            method: "POST",
            body: JSON.stringify({ guestId: guestSelect.value })
        });
        chatMessages.replaceChildren();
        showConcierge(guest);
    } catch (error) {
        showError(error.message);
    }
});

logoutButton.addEventListener("click", async () => {
    try {
        await request("/api/logout", { method: "POST" });
        chatMessages.replaceChildren();
        showLogin();
    } catch (error) {
        showError(error.message);
    }
});

chatForm.addEventListener("submit", event => {
    event.preventDefault();
    sendMessage(messageInput.value);
});

async function initialize() {
    try {
        const guests = await request("/api/guests");
        guestSelect.replaceChildren();
        for (const guest of guests) {
            const option = document.createElement("option");
            option.value = guest.id;
            option.textContent = `${guest.name} (room ${guest.room})`;
            guestSelect.append(option);
        }

        const guest = await request("/api/session");
        showConcierge(guest);
        if (guest.pendingApproval) {
            addApprovalCard(guest.pendingApproval);
        }
    } catch (error) {
        if (error.message !== "Please log in first.") {
            showError(error.message);
        }
        showLogin();
    }
}

initialize();
