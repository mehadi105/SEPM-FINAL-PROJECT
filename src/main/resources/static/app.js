(() => {
  const navigationButtons = document.querySelectorAll("[data-view]");
  const roleNavigation = document.querySelectorAll("[data-role-nav]");
  const panels = document.querySelectorAll("[data-view-panel]");
  const status = document.querySelector(".view-status");
  const notice = document.querySelector("[data-app-notice]");
  const authHeading = document.querySelector("[data-auth-heading]");
  const authKicker = document.querySelector("[data-auth-kicker]");
  const authFeedback = document.querySelector("[data-auth-feedback]");
  const authForms = document.querySelectorAll("[data-auth-form]");
  const authModeButtons = document.querySelectorAll("[data-auth-mode]");
  const companyField = document.querySelector("[data-company-field]");
  const companyInput = document.querySelector("#register-company-name");
  const roleInput = document.querySelector("#register-role");
  const loginEmail = document.querySelector("#login-email");
  const loginPassword = document.querySelector("#login-password");
  const registerForm = document.querySelector('[data-auth-form="register"]');
  const loginForm = document.querySelector('[data-auth-form="login"]');
  const roleViews = { buyer: "BUYER", seller: "SELLER", admin: "ADMIN" };
  const panelNames = {
    overview: "Overview",
    buyer: "Buyer workspace",
    seller: "Seller workspace",
    admin: "Admin workspace",
    browse: "Public tender directory",
    auth: "Account access"
  };
  const registerableRoles = new Set(["BUYER", "SELLER"]);

  let sessionToken = null;
  let currentUser = null;
  let requestInProgress = false;

  class ApiError extends Error {
    constructor(statusCode, message) {
      super(message);
      this.name = "ApiError";
      this.statusCode = statusCode;
    }
  }

  function setNotice(message, tone) {
    if (!notice) return;
    const strong = notice.querySelector("strong");
    const detail = notice.querySelector("span");
    if (strong) strong.textContent = tone === "error" ? "Service notice" : "TenderHaat";
    if (detail) detail.textContent = ` ${message}`;
  }

  function setFeedback(message, tone) {
    if (!authFeedback) return;
    authFeedback.textContent = message;
    authFeedback.dataset.tone = tone;
    authFeedback.hidden = !message;
    authFeedback.setAttribute("role", tone === "error" ? "alert" : "status");
    authFeedback.setAttribute("aria-live", tone === "error" ? "assertive" : "polite");
  }

  function responseMessage(statusCode, serverMessage, path) {
    const tenderRequest = typeof path === "string" && path.startsWith("/api/tenders");
    const defaults = {
      400: tenderRequest
        ? "Tender information is missing or invalid. Check the deadline, title, description, and budget."
        : "Some information is missing or invalid. Review the form and try again.",
      401: path === "/api/auth/me"
        ? "Your session could not be verified. Please sign in again."
        : path === "/api/auth/logout"
          ? "The session token was not accepted. You have been signed out locally."
          : tenderRequest
            ? "Sign in as the authorized Buyer to access this action."
            : "The email or password was not accepted.",
      403: tenderRequest
        ? "Access denied. The tender must belong to your Buyer organization, and the server must authorize the action."
        : "Access denied. Public registration is limited to Buyer and Seller accounts.",
      409: tenderRequest
        ? "The tender state changed or the operation is not allowed in its current status."
        : "An account or organization name with this email/name already exists.",
      503: path === "/api/auth/logout"
        ? "The server could not confirm token revocation. The token was removed from this page but may remain valid until it expires."
        : "Authentication is temporarily unavailable while database integration is pending. Please try again later."
    };
    const fallback = defaults[statusCode] || "The request could not be completed. Please try again.";
    return typeof serverMessage === "string" && serverMessage.trim()
      ? `${fallback} ${serverMessage.trim()}`
      : fallback;
  }

  async function request(path, options) {
    const requestOptions = options || {};
    const headers = { Accept: "application/json" };
    if (requestOptions.body !== undefined) {
      headers["Content-Type"] = "application/json";
    }
    if (requestOptions.token) {
      headers.Authorization = `Bearer ${requestOptions.token}`;
    }

    let response;
    try {
      response = await fetch(path, {
        method: requestOptions.method || "GET",
        headers,
        body: requestOptions.body === undefined ? undefined : JSON.stringify(requestOptions.body),
        cache: "no-store",
        credentials: "omit"
      });
    } catch {
      throw new ApiError(0, "Could not reach TenderHaat. Check your connection and try again.");
    }

    let payload = null;
    if (response.status !== 204) {
      const contentType = response.headers.get("content-type") || "";
      if (contentType.includes("application/json")) {
        try {
          payload = await response.json();
        } catch {
          throw new ApiError(response.status, "The server returned an unreadable response.");
        }
      }
    }

    if (!response.ok) {
      const message = payload && typeof payload.message === "string" ? payload.message : "";
      throw new ApiError(response.status, responseMessage(response.status, message, path));
    }

    return payload;
  }

  function clearSession() {
    sessionToken = null;
    currentUser = null;
    roleNavigation.forEach((button) => {
      button.hidden = true;
    });

    document.querySelectorAll("[data-auth-mode]").forEach((button) => {
      button.hidden = false;
    });
    const accountSummary = document.querySelector("[data-account-summary]");
    const logoutButton = document.querySelector('[data-action="logout"]');
    if (accountSummary) accountSummary.hidden = true;
    if (logoutButton) logoutButton.hidden = true;
  }

  function setAuthenticatedUser(user) {
    currentUser = user;
    roleNavigation.forEach((button) => {
      button.hidden = button.dataset.roleNav !== user.role;
    });
    document.querySelectorAll("[data-auth-mode]").forEach((button) => {
      button.hidden = true;
    });

    const accountSummary = document.querySelector("[data-account-summary]");
    const logoutButton = document.querySelector('[data-action="logout"]');
    if (accountSummary) {
      accountSummary.textContent = `${user.email} · ${user.role}`;
      accountSummary.hidden = false;
    }
    if (logoutButton) logoutButton.hidden = false;
  }

  function showView(viewName, moveFocus) {
    const roleRequired = roleViews[viewName];
    if (currentUser && roleRequired && currentUser.role !== roleRequired) {
      const userView = currentUser.role.toLowerCase();
      if (status) {
        status.textContent = `Only the ${currentUser.role} workspace is shown for this session. The server remains responsible for authorization.`;
      }
      showView(userView, moveFocus);
      return;
    }

    const activePanel = document.querySelector(`[data-view-panel="${viewName}"]`);
    if (!activePanel) return;

    panels.forEach((panel) => {
      panel.hidden = panel !== activePanel;
    });

    if (viewName === "browse") loadPublicTenders();
    if (viewName === "buyer" && currentUser?.role === "BUYER" && sessionToken) loadOwnTenders();

    const selectedNavView = viewName === "auth" ? "overview" : viewName;
    navigationButtons.forEach((button) => {
      const selected = button.dataset.view === selectedNavView;
      button.classList.toggle("is-active", selected && button.classList.contains("nav-link"));
      if (!button.classList.contains("nav-link")) return;
      if (selected) {
        button.setAttribute("aria-current", "page");
      } else {
        button.removeAttribute("aria-current");
      }
    });

    if (status) {
      status.textContent = viewName === "auth"
        ? "Account access selected. Authentication depends on the TenderHaat API."
        : `${panelNames[viewName]} selected. Workspace controls do not replace server-side authorization.`;
    }

    if (moveFocus) {
      const heading = activePanel.querySelector("h1");
      if (heading) {
        heading.setAttribute("tabindex", "-1");
        heading.focus();
      }
    }
  }

  function showAuth(mode, moveFocus) {
    authForms.forEach((form) => {
      form.hidden = form.dataset.authForm !== mode;
    });
    if (authHeading) authHeading.textContent = mode === "register" ? "Create your account" : "Sign in";
    if (authKicker) authKicker.textContent = mode === "register" ? "BUYER OR SELLER ACCOUNT" : "YOUR ACCOUNT";
    setFeedback("", "info");
    showView("auth", false);

    if (moveFocus) {
      const firstField = document.querySelector(`[data-auth-form="${mode}"] input, [data-auth-form="${mode}"] select`);
      if (firstField) firstField.focus();
    }
  }

  function updateCompanyField() {
    if (companyField) companyField.hidden = false;
    if (companyInput) companyInput.required = true;
  }

  function validateForm(form) {
    const password = form.elements.password;
    if (password && password.value.length > 128) {
      password.setCustomValidity("Password must not exceed 128 characters.");
    } else if (password) {
      password.setCustomValidity("");
    }

    if (form === registerForm) {
      const fullName = form.elements.fullName;
      fullName.setCustomValidity(
        fullName.value.trim().length < 2 ? "Full name must be at least 2 characters." : ""
      );
      if (!registerableRoles.has(roleInput.value)) {
        roleInput.setCustomValidity("Choose Buyer or Seller.");
      } else {
        roleInput.setCustomValidity("");
      }
      if (!companyInput.value.trim()) {
        companyInput.setCustomValidity("Organization or company name is required.");
      } else {
        companyInput.setCustomValidity("");
      }
    }

    if (!form.checkValidity()) {
      form.reportValidity();
      return false;
    }
    return true;
  }

  function setBusy(isBusy, submitButton, defaultLabel, busyLabel) {
    requestInProgress = isBusy;
    if (submitButton) {
      submitButton.disabled = isBusy;
      submitButton.textContent = isBusy ? busyLabel : defaultLabel;
    }
    authModeButtons.forEach((button) => {
      button.disabled = isBusy;
    });
  }

  function formatApiError(error) {
    if (error instanceof ApiError) return error.message;
    return "An unexpected error occurred. Please try again.";
  }

  async function handleRegistration(event) {
    event.preventDefault();
    if (requestInProgress || !validateForm(registerForm)) return;

    const formData = new FormData(registerForm);
    const role = String(formData.get("role"));
    if (!registerableRoles.has(role)) {
      setFeedback("Choose Buyer or Seller. Administrator accounts cannot be created through public registration.", "error");
      return;
    }

    const body = {
      fullName: String(formData.get("fullName")).trim(),
      email: String(formData.get("email")).trim(),
      password: String(formData.get("password")),
      role,
      companyName: String(formData.get("companyName")).trim()
    };
    const submitButton = registerForm.querySelector('[type="submit"]');
    setFeedback("", "info");
    setBusy(true, submitButton, "Create account", "Creating account…");

    try {
      const user = await request("/api/auth/register", { method: "POST", body });
      if (!user || typeof user.email !== "string" || typeof user.role !== "string"
        || !registerableRoles.has(user.role) || user.role !== role
        || user.email.toLowerCase() !== body.email.toLowerCase()) {
        throw new ApiError(201, "The registration response did not match the submitted account. Please contact support.");
      }

      registerForm.reset();
      updateCompanyField();
      loginEmail.value = user.email;
      loginPassword.value = "";
      showAuth("login", false);
      setFeedback(`Account created for ${user.email}. Sign in to verify your account and open its workspace.`, "success");
      setNotice("Registration completed. Sign in to verify your account.", "success");
    } catch (error) {
      registerForm.elements.password.value = "";
      setFeedback(formatApiError(error), "error");
      setNotice(formatApiError(error), "error");
    } finally {
      setBusy(false, submitButton, "Create account", "Creating account…");
    }
  }

  async function handleLogin(event) {
    event.preventDefault();
    if (requestInProgress || !validateForm(loginForm)) return;

    const formData = new FormData(loginForm);
    const body = {
      email: String(formData.get("email")).trim(),
      password: String(formData.get("password"))
    };
    const submitButton = loginForm.querySelector('[type="submit"]');
    setFeedback("", "info");
    setBusy(true, submitButton, "Sign in", "Signing in…");

    try {
      const tokenResponse = await request("/api/auth/login", { method: "POST", body });
      if (!tokenResponse || typeof tokenResponse.token !== "string" || !tokenResponse.token
        || tokenResponse.tokenType !== "Bearer" || typeof tokenResponse.expiresInMinutes !== "number"
        || !tokenResponse.user || typeof tokenResponse.user.email !== "string"
        || typeof tokenResponse.user.role !== "string") {
        throw new ApiError(200, "The login response did not match the authentication API contract.");
      }

      const principal = await request("/api/auth/me", { token: tokenResponse.token });
      const allowedRoles = new Set(["ADMIN", "BUYER", "SELLER"]);
      if (!principal || principal.authenticated !== true || !allowedRoles.has(principal.role)
        || principal.role !== tokenResponse.user.role
        || typeof principal.email !== "string"
        || principal.email.toLowerCase() !== tokenResponse.user.email.toLowerCase()) {
        throw new ApiError(200, "The authenticated account could not be verified against the login response.");
      }

      sessionToken = tokenResponse.token;
      setAuthenticatedUser({ email: principal.email, role: principal.role });
      loginPassword.value = "";
      loginForm.reset();
      const workspace = principal.role.toLowerCase();
      showView(workspace, false);
      setNotice(`Signed in as ${principal.role}. Role navigation is a UI convenience; the server enforces access.`, "success");
    } catch (error) {
      loginPassword.value = "";
      setFeedback(formatApiError(error), "error");
      setNotice(formatApiError(error), "error");
    } finally {
      setBusy(false, submitButton, "Sign in", "Signing in…");
    }
  }

  async function handleLogout() {
    if (requestInProgress || !sessionToken) return;
    const token = sessionToken;
    const logoutButton = document.querySelector('[data-action="logout"]');
    setBusy(true, logoutButton, "Log out", "Signing out…");
    try {
      await request("/api/auth/logout", { method: "POST", token });
      clearSession();
      showView("overview", false);
      setNotice("Signed out. The server confirmed token revocation.", "success");
    } catch (error) {
      clearSession();
      showView("overview", false);
      setNotice(`Signed out locally. ${formatApiError(error)}`, "error");
    } finally {
      setBusy(false, logoutButton, "Log out", "Signing out…");
    }
  }

  function escapeHtml(value) {
    return String(value ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#039;");
  }

  function formatInstant(value) {
    if (!value) return "Not set";
    const date = new Date(value);
    return Number.isNaN(date.getTime())
      ? "Invalid date"
      : new Intl.DateTimeFormat(undefined, {
          year: "numeric",
          month: "short",
          day: "numeric",
          hour: "2-digit",
          minute: "2-digit"
        }).format(date);
  }

  function formatBudget(value) {
    if (value === null || value === undefined || value === "") return "Not set";
    const number = Number(value);
    return Number.isFinite(number)
      ? new Intl.NumberFormat(undefined, { style: "currency", currency: "BDT", maximumFractionDigits: 2 }).format(number)
      : String(value);
  }

  function setTenderFeedback(elementName, message, tone) {
    const feedback = document.querySelector(`[data-${elementName}-feedback]`);
    if (!feedback) return;
    feedback.textContent = message;
    feedback.hidden = !message;
    feedback.dataset.tone = tone || "info";
  }

  function showBuyerPanel(panelName) {
    document.querySelectorAll("[data-buyer-panel]").forEach((panel) => {
      panel.hidden = panel.dataset.buyerPanel !== panelName;
    });
    document.querySelectorAll("[data-buyer-tab]").forEach((tab) => {
      tab.setAttribute("aria-selected", tab.dataset.buyerTab === panelName ? "true" : "false");
    });
  }

  function renderTenderCards(container, tenders, ownTenders) {
    if (!container) return;
    if (!Array.isArray(tenders) || tenders.length === 0) {
      container.innerHTML = '<div class="empty-state tender-empty">No tenders match the current filters.</div>';
      return;
    }
    container.innerHTML = tenders.map((tender) => {
      const status = escapeHtml(tender.status || "UNKNOWN");
      const description = escapeHtml(tender.description || "");
      const actions = ownTenders
        ? `
          <button class="button button-outline button-small" type="button" data-tender-action="detail" data-tender-id="${tender.id}">Details</button>
          ${tender.status === "DRAFT" ? `
            <button class="button button-outline button-small" type="button" data-tender-action="edit" data-tender-id="${tender.id}">Edit draft</button>
            <button class="button button-primary button-small" type="button" data-tender-action="publish" data-tender-id="${tender.id}">Publish</button>
            <button class="button button-danger button-small" type="button" data-tender-action="delete" data-tender-id="${tender.id}">Delete</button>` : ""}
          ${tender.status === "PUBLISHED" || tender.status === "CLOSED" ? `
            <button class="button button-outline button-small" type="button" data-tender-action="cancel" data-tender-id="${tender.id}">Cancel</button>` : ""}
          ${tender.status === "PUBLISHED" ? `
            <button class="button button-primary button-small" type="button" data-tender-action="close" data-tender-id="${tender.id}">Close</button>` : ""}`
        : `<button class="button button-outline button-small" type="button" data-tender-action="public-detail" data-tender-id="${tender.id}">View details</button>`;
      return `
        <article class="tender-card">
          <div class="tender-card-heading">
            <div>
              <p class="tender-code">${escapeHtml(tender.tenderCode || "NO CODE")}</p>
              <h2>${escapeHtml(tender.title)}</h2>
            </div>
            <span class="status-badge status-${status.toLowerCase()}">${status}</span>
          </div>
          <p class="tender-description">${description}</p>
          <dl class="tender-meta">
            <div><dt>Organization</dt><dd>${escapeHtml(tender.buyerOrgName || "Not available")}</dd></div>
            <div><dt>Deadline</dt><dd>${escapeHtml(formatInstant(tender.submissionDeadline))}</dd></div>
            <div><dt>Budget</dt><dd>${escapeHtml(formatBudget(tender.estimatedBudget))}</dd></div>
          </dl>
          <div class="tender-actions">${actions}</div>
        </article>`;
    }).join("");
  }

  async function loadPublicTenders() {
    const container = document.querySelector("[data-browse-list]");
    const statusBadge = document.querySelector("[data-browse-status]");
    const feedback = document.querySelector("[data-browse-feedback]");
    if (!container) return;

    if (statusBadge) statusBadge.textContent = "LOADING";
    if (feedback) {
      feedback.hidden = true;
      feedback.textContent = "";
    }
    container.innerHTML = '<div class="loading-state">Loading public tenders…</div>';

    const params = new URLSearchParams();
    const statusValue = document.querySelector("#browse-status")?.value;
    const keyword = document.querySelector("#browse-keyword")?.value.trim();
    const minBudget = document.querySelector("#browse-min-budget")?.value;
    const maxBudget = document.querySelector("#browse-max-budget")?.value;
    const openOnly = document.querySelector("#browse-open-only")?.checked;
    if (statusValue) params.set("status", statusValue);
    if (keyword) params.set("keyword", keyword);
    if (minBudget) params.set("minBudget", minBudget);
    if (maxBudget) params.set("maxBudget", maxBudget);
    if (openOnly) params.set("openOnly", "true");

    try {
      const tenders = await request(`/api/tenders${params.size ? `?${params}` : ""}`);
      renderTenderCards(container, tenders, false);
      if (statusBadge) statusBadge.textContent = `${tenders.length} RESULT${tenders.length === 1 ? "" : "S"}`;
    } catch (error) {
      container.innerHTML = '<div class="empty-state tender-empty">Public tenders could not be loaded.</div>';
      if (feedback) {
        feedback.textContent = formatApiError(error);
        feedback.dataset.tone = "error";
        feedback.hidden = false;
      }
      if (statusBadge) statusBadge.textContent = "LOAD FAILED";
    }
  }

  async function loadOwnTenders() {
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      setTenderFeedback("buyer", "Sign in as Buyer to load tenders owned by your organization.", "error");
      const container = document.querySelector("[data-own-tender-list]");
      if (container) container.innerHTML = '<div class="empty-state tender-empty">Authentication required.</div>';
      return;
    }

    const container = document.querySelector("[data-own-tender-list]");
    if (container) container.innerHTML = '<div class="loading-state">Loading your tenders…</div>';
    setTenderFeedback("buyer", "", "info");
    const params = new URLSearchParams();
    const statusValue = document.querySelector("#buyer-status")?.value;
    const keyword = document.querySelector("#buyer-keyword")?.value.trim();
    if (statusValue) params.set("status", statusValue);
    if (keyword) params.set("keyword", keyword);

    try {
      const tenders = await request(`/api/tenders/mine${params.size ? `?${params}` : ""}`, { token: sessionToken });
      renderTenderCards(container, tenders, true);
      document.querySelector("[data-buyer-status]").textContent = `${tenders.length} TENDER${tenders.length === 1 ? "" : "S"}`;
    } catch (error) {
      if (container) container.innerHTML = '<div class="empty-state tender-empty">My tenders could not be loaded.</div>';
      setTenderFeedback("buyer", formatApiError(error), "error");
      document.querySelector("[data-buyer-status]").textContent = "LOAD FAILED";
    }
  }

  async function openTenderDetail(id, ownTender) {
    const panel = document.querySelector('[data-buyer-panel="detail"]');
    const detail = document.querySelector("[data-tender-detail]");
    showBuyerPanel("detail");
    if (detail) detail.innerHTML = '<div class="loading-state">Loading tender details…</div>';

    try {
      const tender = await request(`/api/tenders/${encodeURIComponent(id)}`, ownTender ? { token: sessionToken } : {});
      if (detail) {
        detail.innerHTML = `
          <div class="card-heading tender-detail-heading">
            <div><p class="card-kicker">${escapeHtml(tender.tenderCode || "NO CODE")}</p><h2>${escapeHtml(tender.title)}</h2></div>
            <span class="status-badge status-${String(tender.status).toLowerCase()}">${escapeHtml(tender.status)}</span>
          </div>
          <p class="tender-detail-description">${escapeHtml(tender.description)}</p>
          <dl class="tender-detail-grid">
            <div><dt>Organization</dt><dd>${escapeHtml(tender.buyerOrgName || "Not available")}</dd></div>
            <div><dt>Deadline</dt><dd>${escapeHtml(formatInstant(tender.submissionDeadline))}</dd></div>
            <div><dt>Estimated budget</dt><dd>${escapeHtml(formatBudget(tender.estimatedBudget))}</dd></div>
            <div><dt>Status</dt><dd>${escapeHtml(tender.status)}</dd></div>
            <div><dt>Created by</dt><dd>${escapeHtml(tender.createdByName || "Not available")}</dd></div>
            <div><dt>Created</dt><dd>${escapeHtml(formatInstant(tender.createdAt))}</dd></div>
          </dl>
          <div class="tender-actions">
            ${ownTender ? '<button class="button button-outline" type="button" data-buyer-action="back-to-list">Back to my tenders</button>' : '<button class="button button-outline" type="button" data-buyer-action="back-to-browse">Back to public tenders</button>'}
          </div>`;
      }
    } catch (error) {
      if (detail) detail.innerHTML = '<div class="empty-state tender-empty">Tender details could not be loaded.</div>';
      setTenderFeedback(ownTender ? "buyer" : "browse", formatApiError(error), "error");
    }
  }

  function startTenderCreate() {
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      showAuth("login", true);
      setFeedback("Sign in as a Buyer to create a tender.", "error");
      return;
    }
    showBuyerPanel("create");
    const form = document.querySelector("[data-tender-form]");
    form.reset();
    form.elements.tenderId.value = "";
    document.querySelector("[data-tender-form-kicker]").textContent = "NEW DRAFT";
    document.querySelector("[data-tender-form-heading]").textContent = "Create a tender";
    document.querySelector("[data-tender-submit]").textContent = "Create draft";
  }

  async function startTenderEdit(id) {
    try {
      const tender = await request(`/api/tenders/${encodeURIComponent(id)}`, { token: sessionToken });
      if (tender.status !== "DRAFT") {
        setTenderFeedback("buyer", "Only DRAFT tenders can be edited.", "error");
        return;
      }
      showBuyerPanel("create");
      const form = document.querySelector("[data-tender-form]");
      form.elements.tenderId.value = tender.id;
      form.elements.tenderCode.value = tender.tenderCode || "";
      form.elements.title.value = tender.title || "";
      form.elements.description.value = tender.description || "";
      form.elements.estimatedBudget.value = tender.estimatedBudget ?? "";
      const deadline = new Date(tender.submissionDeadline);
      const localDeadline = new Date(deadline.getTime() - deadline.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
      form.elements.submissionDeadline.value = localDeadline;
      document.querySelector("[data-tender-form-kicker]").textContent = "DRAFT";
      document.querySelector("[data-tender-form-heading]").textContent = "Edit draft tender";
      document.querySelector("[data-tender-submit]").textContent = "Save draft";
    } catch (error) {
      setTenderFeedback("buyer", formatApiError(error), "error");
    }
  }

  async function submitTenderForm(event) {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.checkValidity()) {
      form.reportValidity();
      return;
    }
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      setTenderFeedback("buyer", "Sign in as Buyer to manage tenders.", "error");
      return;
    }

    const formData = new FormData(form);
    const title = String(formData.get("title")).trim();
    const description = String(formData.get("description")).trim();
    const tenderCode = String(formData.get("tenderCode")).trim();
    const deadlineInput = String(formData.get("submissionDeadline"));
    const deadline = new Date(deadlineInput);
    const budget = String(formData.get("estimatedBudget")).trim();
    if (title.length < 3 || description.length < 10 || !Number.isFinite(deadline.getTime()) || Number(budget) <= 0) {
      setTenderFeedback("buyer", "Check title, description, deadline, and estimated budget.", "error");
      return;
    }

    const body = {
      title,
      description,
      submissionDeadline: deadline.toISOString(),
      estimatedBudget: Number(budget)
    };
    if (form.elements.tenderId.value === "") body.tenderCode = tenderCode || null;

    const submitButton = document.querySelector("[data-tender-submit]");
    submitButton.disabled = true;
    submitButton.textContent = form.elements.tenderId.value ? "Saving…" : "Creating…";
    try {
      const id = form.elements.tenderId.value;
      const tender = id
        ? await request(`/api/tenders/${encodeURIComponent(id)}`, { method: "PUT", token: sessionToken, body })
        : await request("/api/tenders", { method: "POST", token: sessionToken, body });
      setTenderFeedback("buyer", id ? "Draft tender updated." : "Draft tender created.", "success");
      showBuyerPanel("list");
      await loadOwnTenders();
      if (tender?.id) await openTenderDetail(tender.id, true);
    } catch (error) {
      setTenderFeedback("buyer", formatApiError(error), "error");
    } finally {
      submitButton.disabled = false;
      submitButton.textContent = form.elements.tenderId.value ? "Save draft" : "Create draft";
    }
  }

  async function tenderAction(action, id) {
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      showAuth("login", true);
      setFeedback("Sign in as Buyer to manage tenders.", "error");
      return;
    }
    if (action === "edit") return startTenderEdit(id);
    if (action === "detail" || action === "public-detail") return openTenderDetail(id, action === "detail");

    if ((action === "delete" || action === "cancel") && !window.confirm(`Confirm ${action === "delete" ? "deletion" : "cancellation"} of tender #${id}?`)) return;

    const endpoint = {
      publish: `/api/tenders/${id}/publish`,
      close: `/api/tenders/${id}/close`,
      cancel: `/api/tenders/${id}/cancel`,
      delete: `/api/tenders/${id}`
    }[action];
    if (!endpoint) return;

    try {
      if (action === "delete") {
        await request(endpoint, { method: "DELETE", token: sessionToken });
      } else if (action === "cancel") {
        await request(endpoint, { method: "POST", token: sessionToken, body: { reason: null } });
      } else {
        await request(endpoint, { method: "POST", token: sessionToken });
      }
      setTenderFeedback("buyer", `Tender ${action === "delete" ? "deleted" : `${action}d successfully`}.`, "success");
      showBuyerPanel("list");
      await loadOwnTenders();
    } catch (error) {
      setTenderFeedback("buyer", formatApiError(error), "error");
    }
  }

  navigationButtons.forEach((button) => {
    button.addEventListener("click", () => {
      showView(button.dataset.view, true);
    });
  });

  document.querySelector('[data-action="browse-tenders"]')?.addEventListener("click", loadPublicTenders);
  document.querySelector('[data-action="load-own-tenders"]')?.addEventListener("click", loadOwnTenders);
  document.querySelector("[data-tender-form]")?.addEventListener("submit", submitTenderForm);
  document.querySelector('[data-buyer-action="new-tender"]')?.addEventListener("click", startTenderCreate);
  document.querySelector('[data-buyer-action="cancel-form"]')?.addEventListener("click", () => showBuyerPanel("list"));

  document.querySelectorAll("[data-buyer-tab]").forEach((tab) => {
    tab.addEventListener("click", () => {
      if (tab.dataset.buyerTab === "create") startTenderCreate();
      else showBuyerPanel("list");
    });
  });

  document.addEventListener("click", (event) => {
    const tenderActionButton = event.target.closest("[data-tender-action]");
    if (tenderActionButton) {
      tenderAction(tenderActionButton.dataset.tenderAction, tenderActionButton.dataset.tenderId);
    }
    const buyerActionButton = event.target.closest("[data-buyer-action]");
    if (buyerActionButton) {
      if (buyerActionButton.dataset.buyerAction === "back-to-list") showBuyerPanel("list");
      if (buyerActionButton.dataset.buyerAction === "back-to-browse") showView("browse", true);
    }
  });

  document.querySelectorAll('a[href="#overview"]').forEach((link) => {
    link.addEventListener("click", (event) => {
      event.preventDefault();
      showView("overview", true);
    });
  });

  authModeButtons.forEach((button) => {
    button.addEventListener("click", () => {
      if (!requestInProgress) showAuth(button.dataset.authMode, true);
    });
  });

  roleInput.addEventListener("change", updateCompanyField);
  registerForm.addEventListener("submit", handleRegistration);
  loginForm.addEventListener("submit", handleLogin);
  document.querySelector('[data-action="logout"]').addEventListener("click", handleLogout);
  updateCompanyField();
})();
