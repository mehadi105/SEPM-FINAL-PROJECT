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
  let sellerBids = [];
  let sellerOpenTendersCount = null;
  let sellerAwardsCount = null;
  let adminQueueCount = null;
  let adminQueueBudget = 0;
  let adminAwardsCount = null;
  let adminTender = null;
  let publicTenders = [];
  let publicSearchSequence = 0;

  class ApiError extends Error {
    constructor(statusCode, message) {
      super(message);
      this.name = "ApiError";
      this.statusCode = statusCode;
    }
  }

  function setNotice(message, tone) {
    if (!notice) return;
    const bar = notice.closest("[data-notice-bar]");
    if (bar) bar.dataset.tone = tone || "info";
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
    const authRequest = typeof path === "string" && path.startsWith("/api/auth");
    const defaults = {
      400: tenderRequest
        ? "Tender information is missing or invalid. Check the deadline, title, description, and budget."
        : "Some information is missing or invalid. Review the form and try again.",
      401: path === "/api/auth/me"
        ? "Your session could not be verified. Please sign in again."
        : path === "/api/auth/logout"
          ? "Your session was not recognized. You have been signed out of this page."
          : authRequest
            ? "The email or password was not accepted."
            : "Your session is missing, expired, or not authorized for this request. Sign in again if needed.",
      403: tenderRequest
        ? "Your account cannot manage this tender. Check that it belongs to your organization."
        : "Your account does not have access to this information or action.",
      409: tenderRequest
        ? "The tender state changed or the operation is not allowed in its current status."
        : authRequest
          ? "An account or organization name with this email/name already exists."
          : "The resource state changed or the operation is not allowed in its current status.",
      503: path === "/api/auth/logout"
        ? "You have been signed out of this page. We could not confirm that your session ended across the service."
        : "The service is temporarily unavailable. Please try again later."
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
          throw new ApiError(response.status, "We could not read the response. Please try again.");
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
    sellerBids = [];
    sellerOpenTendersCount = null;
    sellerAwardsCount = null;
    adminQueueCount = null;
    adminQueueBudget = 0;
    adminAwardsCount = null;
    adminTender = null;
    ["buyer", "seller", "admin"].forEach((scope) => {
      const strip = document.querySelector(`[data-${scope}-metrics]`);
      if (strip) {
        strip.replaceChildren();
        strip.hidden = true;
      }
    });
    setCollection(document.querySelector("[data-seller-bid-list]"), "Sign in as a supplier to view your submissions.");
    setCollection(document.querySelector("[data-seller-awards]"), "Sign in as a supplier to view award results.");
    setCollection(document.querySelector("[data-buyer-approvals]"), "Sign in as a buyer to view recommendations.");
    setCollection(document.querySelector("[data-buyer-awards]"), "Sign in as a buyer to view awarded contracts.");
    setCollection(document.querySelector("[data-admin-queue]"), "Sign in as an evaluator to review closed tenders.");
    setCollection(document.querySelector("[data-admin-awards]"), "Sign in as an evaluator to view award records.");
    const adminReview = document.querySelector("[data-admin-review]");
    if (adminReview) {
      adminReview.replaceChildren();
      adminReview.hidden = true;
    }
    const buyerApprovalDetail = document.querySelector("[data-buyer-approval-detail]");
    if (buyerApprovalDetail) {
      buyerApprovalDetail.replaceChildren();
      buyerApprovalDetail.hidden = true;
    }
    roleNavigation.forEach((button) => {
      button.hidden = true;
    });

    document.querySelectorAll("[data-auth-mode]").forEach((button) => {
      button.hidden = false;
    });
    const accountSummary = document.querySelector("[data-account-summary]");
    const logoutButton = document.querySelector('[data-action="logout"]');
    if (accountSummary) {
      accountSummary.replaceChildren();
      accountSummary.hidden = true;
    }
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
      const rolePill = document.createElement("span");
      rolePill.className = "account-role-pill";
      rolePill.dataset.role = user.role;
      rolePill.textContent = ({ BUYER: "Buyer", SELLER: "Supplier", ADMIN: "Evaluator" })[user.role] || user.role;
      const emailSpan = document.createElement("span");
      emailSpan.textContent = user.email;
      accountSummary.replaceChildren(rolePill, emailSpan);
      accountSummary.hidden = false;
    }
    if (logoutButton) logoutButton.hidden = false;
  }

  function showView(viewName, moveFocus) {
    const roleRequired = roleViews[viewName];
    if (roleRequired && !currentUser) {
      showAuth("login", moveFocus);
      const workspace = { BUYER: "buyer", SELLER: "supplier", ADMIN: "evaluation" }[roleRequired];
      setFeedback(`Sign in to open your ${workspace} workspace. You can browse public tenders without an account.`, "info");
      return;
    }
    if (currentUser && roleRequired && currentUser.role !== roleRequired) {
      const userView = currentUser.role.toLowerCase();
      if (status) {
        status.textContent = `Your account has access to its own workspace.`;
      }
      showView(userView, moveFocus);
      return;
    }

    const activePanel = document.querySelector(`[data-view-panel="${viewName}"]`);
    if (!activePanel) return;

    panels.forEach((panel) => {
      panel.hidden = panel !== activePanel;
    });

    if (viewName === "overview") {
      loadOverviewSnapshot();
    }
    if (viewName === "browse") {
      const browseList = document.querySelector("[data-browse-list]");
      const publicDetail = document.querySelector("[data-public-tender-detail]");
      if (browseList) browseList.hidden = false;
      if (publicDetail) publicDetail.hidden = true;
      loadPublicTenders();
    }
    if (viewName === "buyer" && currentUser?.role === "BUYER" && sessionToken) {
      loadOwnTenders();
      loadBuyerWorkflow();
    }
    if (viewName === "seller" && currentUser?.role === "SELLER" && sessionToken) {
      loadSellerTenders();
      loadSellerBids();
      loadSellerAwards();
    }
    if (viewName === "admin" && currentUser?.role === "ADMIN" && sessionToken) {
      loadAdminQueue();
      loadAdminAwards();
    }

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
        ? "Account access selected."
        : `${panelNames[viewName]} selected.`;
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
    document.querySelectorAll("[data-auth-tab]").forEach((tab) => {
      const selected = tab.dataset.authTab === mode;
      tab.classList.toggle("is-active", selected);
      tab.setAttribute("aria-selected", String(selected));
      tab.tabIndex = selected ? 0 : -1;
    });
    if (authHeading) authHeading.textContent = mode === "register" ? "Create your account" : "Sign in";
    if (authKicker) authKicker.textContent = mode === "register" ? "BUYER OR SUPPLIER ACCOUNT" : "YOUR ACCOUNT";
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
        roleInput.setCustomValidity("Choose Buyer or Supplier.");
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
      setFeedback("Choose Buyer or Supplier. Administrator accounts cannot be created through public registration.", "error");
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
        throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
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
      setNotice(`You are signed in. Your workspace is ready.`, "success");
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
      setNotice("You are signed out.", "success");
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

  function setCollection(container, message) {
    if (container) container.innerHTML = `<div class="empty-state tender-empty">${escapeHtml(message)}</div>`;
  }

  function hasAuthorizedBidOpening(tender) {
    const deadline = new Date(tender?.submissionDeadline).getTime();
    return ["CLOSED", "AWARDED"].includes(tender?.status)
      && Number.isFinite(deadline)
      && Date.now() >= deadline;
  }

  function renderMetrics(selector, items) {
    const container = document.querySelector(selector);
    if (!container) return;
    if (!Array.isArray(items) || items.length === 0) {
      container.replaceChildren();
      container.hidden = true;
      return;
    }
    container.innerHTML = items.map((item) => `
      <div class="metric-card">
        <span class="metric-label">${escapeHtml(item.label)}</span>
        <strong class="metric-value">${escapeHtml(item.value)}</strong>
        ${item.sub ? `<span class="metric-sub">${escapeHtml(item.sub)}</span>` : ""}
      </div>`).join("");
    container.hidden = false;
  }

  function deadlineBadgeHtml(tender) {
    if (!tender?.submissionDeadline) return "";
    const deadlineMs = new Date(tender.submissionDeadline).getTime();
    if (!Number.isFinite(deadlineMs)) return "";
    const diffMs = deadlineMs - Date.now();
    if (tender.status === "PUBLISHED" && tender.biddingOpen && diffMs > 0) {
      const totalMinutes = Math.floor(diffMs / 60000);
      const days = Math.floor(totalMinutes / 1440);
      const hours = Math.floor((totalMinutes % 1440) / 60);
      const mins = totalMinutes % 60;
      const remaining = days > 0 ? `${days}d ${hours}h left` : hours > 0 ? `${hours}h ${mins}m left` : `${Math.max(1, mins)}m left`;
      return `<div class="tender-deadline-pill is-open">Open for bidding · ${escapeHtml(remaining)}</div>`;
    }
    if (tender.status === "PUBLISHED" && diffMs <= 0) {
      return '<div class="tender-deadline-pill is-closed">Deadline elapsed · Pending close</div>';
    }
    return "";
  }

  function tenderStepperHtml(status) {
    const normalized = String(status || "").toUpperCase();
    if (normalized === "CANCELLED") {
      return `<div class="stage-stepper" aria-label="Tender lifecycle status">
        <span class="stage-node is-done">Draft</span><span class="stage-line"></span>
        <span class="stage-node is-cancelled">Cancelled</span>
      </div>`;
    }
    const stages = ["DRAFT", "PUBLISHED", "CLOSED", "AWARDED"];
    const labels = { DRAFT: "Draft", PUBLISHED: "Published", CLOSED: "Closed & Evaluation", AWARDED: "Awarded" };
    const idx = stages.indexOf(normalized);
    return `<div class="stage-stepper" aria-label="Tender lifecycle status">${stages.map((stage, i) => {
      const cls = idx === -1 ? "" : i < idx ? "is-done" : i === idx ? (stage === "AWARDED" ? "is-done" : "is-current") : "";
      const lineCls = idx !== -1 && i < idx ? "is-done" : "";
      return `${i > 0 ? `<span class="stage-line ${lineCls}"></span>` : ""}<span class="stage-node ${cls}">${escapeHtml(labels[stage])}</span>`;
    }).join("")}</div>`;
  }

  async function loadOverviewSnapshot() {
    const totalEl = document.querySelector("[data-overview-total]");
    const openEl = document.querySelector("[data-overview-open]");
    const closedEl = document.querySelector("[data-overview-closed]");
    const featuredEl = document.querySelector("[data-overview-featured]");
    const badgeEl = document.querySelector("[data-overview-live-badge]");
    if (!totalEl || !featuredEl) return;

    try {
      const tenders = await request("/api/tenders");
      if (!Array.isArray(tenders)) return;
      const openCount = tenders.filter((t) => t.status === "PUBLISHED" && t.biddingOpen).length;
      const closedCount = tenders.filter((t) => ["CLOSED", "AWARDED"].includes(t.status)).length;
      totalEl.textContent = String(tenders.length);
      if (openEl) openEl.textContent = String(openCount);
      if (closedEl) closedEl.textContent = String(closedCount);
      if (badgeEl) badgeEl.textContent = "LIVE DIRECTORY";

      const latest = tenders[0];
      if (!latest) {
        featuredEl.innerHTML = `
          <div class="preview-featured-head">
            <span class="tender-code">DIRECTORY</span>
            <span class="status-badge status-draft">EMPTY</span>
          </div>
          <p class="preview-featured-title">No public tenders published yet</p>
          <p class="preview-featured-meta">Sign in as a Buyer to publish the first opportunity.</p>`;
      } else {
        const status = String(latest.status || "UNKNOWN").toUpperCase();
        featuredEl.innerHTML = `
          <div class="preview-featured-head">
            <span class="tender-code">${escapeHtml(latest.tenderCode || `TENDER #${latest.id}`)}</span>
            <span class="status-badge status-${escapeHtml(status.toLowerCase())}">${escapeHtml(status)}</span>
          </div>
          <p class="preview-featured-title">${escapeHtml(latest.title)}</p>
          <p class="preview-featured-meta">${escapeHtml(latest.buyerOrgName || "Buyer organization")} · Est. ${escapeHtml(formatBudget(latest.estimatedBudget))}</p>`;
      }
    } catch {
      if (badgeEl) badgeEl.textContent = "UNAVAILABLE";
      featuredEl.innerHTML = '<p class="preview-featured-title">The directory is temporarily unavailable</p><p class="preview-featured-meta">Open Find tenders to try again.</p>';
    }
  }

  function awardCard(award) {
    return `
      <article class="tender-card">
        <div class="tender-card-heading"><div><p class="tender-code">${escapeHtml(award.tenderCode || "AWARDED CONTRACT")}</p>
          <h2>${escapeHtml(award.tenderTitle || "Contract award")}</h2></div><span class="status-badge status-awarded">AWARDED</span></div>
        <dl class="tender-meta">
          <div><dt>Supplier</dt><dd>${escapeHtml(award.supplierOrgName || "Not available")}</dd></div>
          <div><dt>Award amount</dt><dd>${escapeHtml(formatBudget(award.awardAmount))}</dd></div>
          <div><dt>Awarded</dt><dd>${escapeHtml(formatInstant(award.awardedAt))}</dd></div>
        </dl>
      </article>`;
  }

  async function loadSellerTenders() {
    const container = document.querySelector("[data-seller-tender-list]");
    if (!container) return;
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      setCollection(container, "Sign in as a supplier to browse open tenders.");
      return;
    }

    container.innerHTML = '<div class="loading-state">Loading open tenders…</div>';
    setTenderFeedback("seller", "", "info");
    try {
      const tenders = await request("/api/tenders?status=PUBLISHED&openOnly=true");
      if (!Array.isArray(tenders)) throw new ApiError(200, "The tender browse response was not a list.");
      if (!tenders.length) {
        setCollection(container, "There are no currently open tenders.");
      } else {
        container.innerHTML = tenders.map((tender) => `
          <article class="tender-card">
            <div class="tender-card-heading"><div><p class="tender-code">${escapeHtml(tender.tenderCode || "NO CODE")}</p>
              <h2>${escapeHtml(tender.title)}</h2></div><span class="status-badge status-published">PUBLISHED</span></div>
            <p class="tender-description">${escapeHtml(tender.description || "")}</p>
            <dl class="tender-meta">
              <div><dt>Organization</dt><dd>${escapeHtml(tender.buyerOrgName || "Not available")}</dd></div>
              <div><dt>Deadline</dt><dd>${escapeHtml(formatInstant(tender.submissionDeadline))}</dd></div>
              <div><dt>Estimated budget</dt><dd>${escapeHtml(formatBudget(tender.estimatedBudget))}</dd></div>
            </dl>
            <div class="tender-actions"><button class="button button-primary button-small" type="button"
              data-seller-action="start-bid" data-tender-id="${escapeHtml(tender.id)}">Prepare bid</button></div>
            <div data-seller-bid-editor="${escapeHtml(tender.id)}" hidden></div>
          </article>`).join("");
      }
      const statusBadge = document.querySelector("[data-seller-status]");
      if (statusBadge) statusBadge.textContent = `${tenders.length} OPEN TENDER${tenders.length === 1 ? "" : "S"}`;
      sellerOpenTendersCount = tenders.length;
      updateSellerMetrics();
    } catch (error) {
      setCollection(container, "Open tenders could not be loaded.");
      setTenderFeedback("seller", formatApiError(error), "error");
      const statusBadge = document.querySelector("[data-seller-status]");
      if (statusBadge) statusBadge.textContent = "LOAD FAILED";
    }
  }

  async function loadSellerBids() {
    const container = document.querySelector("[data-seller-bid-list]");
    if (!container) return;
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      setCollection(container, "Sign in as a supplier to view your submissions.");
      return;
    }

    container.innerHTML = '<div class="loading-state">Loading your bids…</div>';
    try {
      const bids = await request("/api/bids/mine", { token: sessionToken });
      if (!Array.isArray(bids)) throw new ApiError(200, "The bid response was not a list.");
      sellerBids = bids;
      updateSellerMetrics();
      if (!bids.length) {
        setCollection(container, "You have not submitted any bids.");
        return;
      }
      container.innerHTML = bids.map((bid) => `
        <article class="tender-card">
          <div class="tender-card-heading"><div><p class="tender-code">${escapeHtml(bid.tenderCode || `TENDER #${bid.tenderId}`)}</p>
            <h2>${escapeHtml(bid.tenderTitle || "Your submission")}</h2></div>
            <span class="status-badge status-${escapeHtml(String(bid.status || "unknown").toLowerCase())}">${escapeHtml(bid.status || "UNKNOWN")}</span></div>
          <dl class="tender-meta">
            <div><dt>Your bid amount</dt><dd>${escapeHtml(formatBudget(bid.amount))}</dd></div>
            <div><dt>Submitted</dt><dd>${escapeHtml(formatInstant(bid.submittedAt))}</dd></div>
            <div><dt>Supplier</dt><dd>${escapeHtml(bid.supplierOrgName || "Your organization")}</dd></div>
          </dl>
          <details class="bid-own-details"><summary>View your submitted proposal</summary><p>${escapeHtml(bid.technicalProposal || "Proposal not available.")}</p></details>
          ${bid.status === "SUBMITTED" ? `<div class="tender-actions">
            <button class="button button-outline button-small" type="button" data-seller-action="edit-bid" data-bid-id="${escapeHtml(bid.id)}">Edit bid</button>
            <button class="button button-danger button-small" type="button" data-seller-action="withdraw-bid" data-bid-id="${escapeHtml(bid.id)}">Withdraw</button>
          </div>` : ""}
          ${["AWARDED", "REJECTED"].includes(bid.status) ? `<div class="tender-actions">
            <button class="button button-outline button-small" type="button" data-seller-action="view-award"
              data-bid-id="${escapeHtml(bid.id)}">View tender award result</button>
          </div><div data-seller-award-result="${escapeHtml(bid.id)}" hidden></div>` : ""}
        </article>`).join("");
    } catch (error) {
      setCollection(container, "Your bids could not be loaded.");
      setTenderFeedback("seller", formatApiError(error), "error");
    }
  }

  async function loadSellerAwards() {
    const container = document.querySelector("[data-seller-awards]");
    if (!container) return;
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      setCollection(container, "Sign in as a supplier to view award results.");
      return;
    }
    container.innerHTML = '<div class="loading-state">Loading award results…</div>';
    try {
      const awards = await request("/api/awards/mine", { token: sessionToken });
      if (!Array.isArray(awards)) throw new ApiError(200, "The awards response was not a list.");
      sellerAwardsCount = awards.length;
      updateSellerMetrics();
      container.innerHTML = awards.length
        ? awards.map(awardCard).join("")
        : '<div class="empty-state tender-empty">No awards have been finalized for your organization.</div>';
    } catch (error) {
      setCollection(container, "Award results could not be loaded.");
      setTenderFeedback("seller", formatApiError(error), "error");
    }
  }

  function updateSellerMetrics() {
    if (!currentUser || currentUser.role !== "SELLER") return;
    const activeBids = sellerBids.filter((b) => b.status === "SUBMITTED").length;
    renderMetrics("[data-seller-metrics]", [
      { label: "Open tenders", value: sellerOpenTendersCount ?? "—", sub: "Currently accepting bids" },
      { label: "Active bids", value: activeBids, sub: "Editable before deadline" },
      { label: "Total submissions", value: sellerBids.length, sub: "All bid statuses" },
      { label: "Awarded contracts", value: sellerAwardsCount ?? "—", sub: "Won by your organization" }
    ]);
  }

  async function loadBuyerWorkflow() {
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) return;
    const approvalsContainer = document.querySelector("[data-buyer-approvals]");
    const awardsContainer = document.querySelector("[data-buyer-awards]");
    if (approvalsContainer) approvalsContainer.innerHTML = '<div class="loading-state">Loading pending recommendations…</div>';
    if (awardsContainer) awardsContainer.innerHTML = '<div class="loading-state">Loading awarded contracts…</div>';
    setTenderFeedback("buyer-workflow", "", "info");

    try {
      const approvals = await request("/api/approvals/pending", { token: sessionToken });
      if (!Array.isArray(approvals)) throw new ApiError(200, "The approvals response was not a list.");
      if (approvalsContainer) approvalsContainer.innerHTML = approvals.length
        ? approvals.map((approval) => `
          <article class="tender-card">
            <div class="tender-card-heading"><div><p class="tender-code">${escapeHtml(approval.tenderCode || `TENDER #${approval.tenderId}`)}</p>
              <h2>${escapeHtml(approval.tenderTitle || "Tender recommendation")}</h2></div><span class="status-badge status-closed">PENDING APPROVAL</span></div>
            <dl class="tender-meta">
              <div><dt>Recommended supplier</dt><dd>${escapeHtml(approval.supplierOrgName || "Not available")}</dd></div>
              <div><dt>Recommended amount</dt><dd>${escapeHtml(formatBudget(approval.bidAmount))}</dd></div>
              <div><dt>Scoring method</dt><dd>${escapeHtml(approval.algorithm || "Not available")}</dd></div>
            </dl>
            <p class="card-copy">${escapeHtml(approval.comments || "No recommendation comments provided.")}</p>
            <div class="tender-actions"><button class="button button-primary button-small" type="button"
              data-buyer-action="review-approval" data-tender-id="${escapeHtml(approval.tenderId)}">Review recommendation</button></div>
          </article>`).join("")
        : '<div class="empty-state tender-empty">There are no pending recommendations for your organization.</div>';
    } catch (error) {
      setCollection(approvalsContainer, "Pending recommendations could not be loaded.");
      setTenderFeedback("buyer-workflow", formatApiError(error), "error");
    }

    try {
      const awards = await request("/api/awards/mine", { token: sessionToken });
      if (!Array.isArray(awards)) throw new ApiError(200, "The awards response was not a list.");
      if (awardsContainer) awardsContainer.innerHTML = awards.length
        ? awards.map(awardCard).join("")
        : '<div class="empty-state tender-empty">No contracts have been awarded to your organization.</div>';
    } catch (error) {
      setCollection(awardsContainer, "Awarded contracts could not be loaded.");
      setTenderFeedback("buyer-workflow", formatApiError(error), "error");
    }
  }

  async function reviewBuyerApproval(tenderId) {
    const panel = document.querySelector("[data-buyer-approval-detail]");
    if (!panel) return;
    panel.hidden = false;
    panel.innerHTML = '<div class="loading-state">Loading recommendation and post-close records…</div>';
    try {
      const [tender, approval] = await Promise.all([
        request(`/api/tenders/${encodeURIComponent(tenderId)}`, { token: sessionToken }),
        request(`/api/approvals/tender/${encodeURIComponent(tenderId)}`, { token: sessionToken })
      ]);
      if (!hasAuthorizedBidOpening(tender)) {
        panel.innerHTML = '<p class="empty-state">Bids become available after the tender is closed and its deadline has passed.</p>';
        return;
      }
      const [bids, ranking] = await Promise.all([
        request(`/api/bids/tender/${encodeURIComponent(tenderId)}`, { token: sessionToken }),
        request(`/api/evaluations/tender/${encodeURIComponent(tenderId)}/ranking`, { token: sessionToken })
      ]);
      if (!Array.isArray(bids) || !Array.isArray(ranking.rankings)) {
        throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      }
      const recommendation = approval.activeRecommendation;
      panel.innerHTML = `
        <div class="card-heading"><div><p class="card-kicker">TENDER ${escapeHtml(tender.tenderCode || tender.id)}</p><h2>${escapeHtml(tender.title)}</h2></div>
          <button class="button button-quiet button-small" type="button" data-buyer-action="close-approval">Close review</button></div>
        <p class="card-copy">Review the bids below, then approve the recommendation or return it for another evaluation.</p>
        <div class="review-summary">${recommendation ? `
          <p><strong>Recommended:</strong> ${escapeHtml(recommendation.supplierOrgName)} · ${escapeHtml(formatBudget(recommendation.bidAmount))}</p>
          <p><strong>Scoring method:</strong> ${escapeHtml(recommendation.algorithm || "Not available")}</p>
          <p><strong>Committee comments:</strong> ${escapeHtml(recommendation.comments || "None")}</p>` : '<p>No active recommendation is currently available.</p>'}
        </div>
        <h3>Opened bid summary</h3>
        <div class="table-wrap"><table class="data-table"><thead><tr><th>Supplier</th><th>Amount</th><th>Status</th><th>Rank</th></tr></thead><tbody>
          ${bids.map((bid) => {
            const ranked = ranking.rankings.find((item) => item.bidId === bid.id);
            return `<tr><td>${escapeHtml(bid.supplierOrgName)}</td><td>${escapeHtml(formatBudget(bid.amount))}</td>
              <td>${escapeHtml(bid.status)}</td><td>${ranked ? escapeHtml(ranked.rank) : "Not ranked"}</td></tr>`;
          }).join("") || '<tr><td colspan="4">No active bids were returned.</td></tr>'}
        </tbody></table></div>
        ${recommendation ? `<form class="procurement-form" data-buyer-decision-form>
          <input type="hidden" name="tenderId" value="${escapeHtml(tenderId)}">
          <h3>Record your decision</h3>
          <div class="form-field"><label for="buyer-decision-comments">Comments</label>
            <textarea id="buyer-decision-comments" name="comments" maxlength="2000" rows="3"></textarea></div>
          <div class="form-field"><label for="buyer-reject-decision">If returning/rejecting</label>
            <select id="buyer-reject-decision" name="decision"><option value="RETURNED">Return for re-evaluation</option><option value="REJECTED">Reject recommendation</option></select></div>
          <div class="tender-actions">
            <button class="button button-primary" type="submit" data-decision="approve">Approve and award</button>
            <button class="button button-danger" type="submit" data-decision="reject">Return / reject</button>
          </div>
        </form>` : ""}
        <p class="tender-feedback" data-approval-result role="status" aria-live="polite" hidden></p>`;
    } catch (error) {
      panel.innerHTML = '<div class="empty-state">Approval details could not be loaded.</div>';
      setTenderFeedback("buyer-workflow", formatApiError(error), "error");
    }
  }

  async function loadAdminQueue() {
    const container = document.querySelector("[data-admin-queue]");
    if (!container) return;
    if (!currentUser || currentUser.role !== "ADMIN" || !sessionToken) {
      setCollection(container, "Sign in as an evaluator to review closed tenders.");
      return;
    }
    container.innerHTML = '<div class="loading-state">Loading closed tenders…</div>';
    setTenderFeedback("admin", "", "info");
    try {
      const tenders = await request("/api/tenders?status=CLOSED");
      if (!Array.isArray(tenders)) throw new ApiError(200, "The tender queue response was not a list.");
      const eligible = tenders.filter((tender) => hasAuthorizedBidOpening(tender));
      container.innerHTML = eligible.length ? eligible.map((tender) => `
        <article class="tender-card">
          <div class="tender-card-heading"><div><p class="tender-code">${escapeHtml(tender.tenderCode || "NO CODE")}</p>
            <h2>${escapeHtml(tender.title)}</h2></div><span class="status-badge status-closed">CLOSED</span></div>
          <dl class="tender-meta">
            <div><dt>Buyer</dt><dd>${escapeHtml(tender.buyerOrgName || "Not available")}</dd></div>
            <div><dt>Deadline</dt><dd>${escapeHtml(formatInstant(tender.submissionDeadline))}</dd></div>
            <div><dt>Budget</dt><dd>${escapeHtml(formatBudget(tender.estimatedBudget))}</dd></div>
          </dl>
          <div class="tender-actions"><button class="button button-primary button-small" type="button"
            data-admin-action="review" data-tender-id="${escapeHtml(tender.id)}">Open evaluation</button></div>
        </article>`).join("") : '<div class="empty-state tender-empty">No closed tenders are eligible for evaluation.</div>';
      const statusBadge = document.querySelector("[data-admin-status]");
      if (statusBadge) statusBadge.textContent = `${eligible.length} CLOSED TENDER${eligible.length === 1 ? "" : "S"}`;
      adminQueueCount = eligible.length;
      adminQueueBudget = eligible.reduce((sum, t) => sum + (Number(t.estimatedBudget) || 0), 0);
      updateAdminMetrics();
    } catch (error) {
      setCollection(container, "Closed tenders could not be loaded.");
      setTenderFeedback("admin", formatApiError(error), "error");
      const statusBadge = document.querySelector("[data-admin-status]");
      if (statusBadge) statusBadge.textContent = "LOAD FAILED";
    }
  }

  async function loadAdminAwards() {
    const container = document.querySelector("[data-admin-awards]");
    if (!container) return;
    if (!currentUser || currentUser.role !== "ADMIN" || !sessionToken) {
      setCollection(container, "Sign in as an evaluator to view award records.");
      return;
    }
    container.innerHTML = '<div class="loading-state">Loading award records…</div>';
    try {
      const awards = await request("/api/awards/mine", { token: sessionToken });
      if (!Array.isArray(awards)) throw new ApiError(200, "The awards response was not a list.");
      adminAwardsCount = awards.length;
      updateAdminMetrics();
      container.innerHTML = awards.length
        ? awards.map(awardCard).join("")
        : '<div class="empty-state tender-empty">No contracts have been awarded.</div>';
    } catch (error) {
      setCollection(container, "Award records could not be loaded.");
      setTenderFeedback("admin", formatApiError(error), "error");
    }
  }

  function updateAdminMetrics() {
    if (!currentUser || currentUser.role !== "ADMIN") return;
    renderMetrics("[data-admin-metrics]", [
      { label: "Evaluation queue", value: adminQueueCount ?? "—", sub: "Closed & deadline elapsed" },
      { label: "Queue est. value", value: adminQueueCount === null ? "—" : formatBudget(adminQueueBudget), sub: "Combined estimated budgets" },
      { label: "Awarded contracts", value: adminAwardsCount ?? "—", sub: "Finalized awards" }
    ]);
  }

  async function openAdminReview(tenderId) {
    const panel = document.querySelector("[data-admin-review]");
    if (!panel) return;
    panel.hidden = false;
    panel.innerHTML = '<div class="loading-state">Verifying closure before requesting opened bids…</div>';
    try {
      const tender = await request(`/api/tenders/${encodeURIComponent(tenderId)}`, { token: sessionToken });
      if (!hasAuthorizedBidOpening(tender)) {
        panel.innerHTML = '<p class="empty-state">No bid details were requested. The tender is not confirmed closed past its submission deadline.</p>';
        return;
      }
      adminTender = tender;
      const [bids, evaluations, ranking] = await Promise.all([
        request(`/api/bids/tender/${encodeURIComponent(tenderId)}`, { token: sessionToken }),
        request(`/api/evaluations/tender/${encodeURIComponent(tenderId)}`, { token: sessionToken }),
        request(`/api/evaluations/tender/${encodeURIComponent(tenderId)}/ranking?algorithm=WEIGHTED_SCORE&technicalWeight=70&financialWeight=30&minimumTechnicalScore=0`, { token: sessionToken })
      ]);
      if (!Array.isArray(bids) || !Array.isArray(evaluations) || !Array.isArray(ranking.rankings)) {
        throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      }
      renderAdminReview(panel, tender, bids, evaluations, ranking);
      return true;
    } catch (error) {
      panel.innerHTML = '<div class="empty-state">Evaluation records could not be loaded.</div>';
      setTenderFeedback("admin", formatApiError(error), "error");
      return false;
    }
  }

  function renderAdminReview(panel, tender, bids, evaluations, ranking) {
    const rankedBids = ranking.rankings || [];
    const eligible = rankedBids.filter((item) => item.eligibleForAward);
    const allEvaluated = bids.length > 0 && bids.every((bid) => evaluations.some((evaluation) => evaluation.bidId === bid.id));
    const existingRecommendation = document.querySelector("[data-admin-recommend-form]");
    const recommendationValues = existingRecommendation ? new FormData(existingRecommendation) : null;
    const selectedBidId = recommendationValues?.get("recommendedBidId") || ranking.recommendedBidId;
    const technicalWeightValue = recommendationValues?.get("technicalWeight")
      ?? Number(ranking.technicalWeight ?? 0.7) * 100;
    const financialWeightValue = recommendationValues?.get("financialWeight")
      ?? Number(ranking.financialWeight ?? 0.3) * 100;
    const options = eligible.map((item) => `<option value="${escapeHtml(item.bidId)}" ${String(item.bidId) === String(selectedBidId) ? "selected" : ""}>
      #${escapeHtml(item.rank)} · ${escapeHtml(item.supplierOrgName)} · ${escapeHtml(formatBudget(item.bidAmount))}</option>`).join("");
    const scores = rankedBids.map((item) => `<tr class="${item.rank === 1 && item.eligibleForAward ? "is-top-rank" : ""}"><td><strong>#${escapeHtml(item.rank)}</strong></td><td>${escapeHtml(item.supplierOrgName)}</td>
      <td>${escapeHtml(formatBudget(item.bidAmount))}</td><td>${escapeHtml(item.technicalScore ?? "—")}</td>
      <td>${escapeHtml(item.financialScore ?? "—")}</td><td><strong>${escapeHtml(item.totalScore ?? "—")}</strong></td>
      <td><span class="status-badge ${item.eligibleForAward ? "status-qualified" : "status-disqualified"}">${item.eligibleForAward ? "Eligible" : "Not eligible"}</span></td></tr>`).join("");
    const bidMarkup = bids.map((bid) => {
      const evaluation = evaluations.find((item) => item.bidId === bid.id);
      const technicalId = `technical-score-${bid.id}`;
      const financialId = `financial-score-${bid.id}`;
      const qualifiedId = `qualified-${bid.id}`;
      const remarksId = `evaluation-remarks-${bid.id}`;
      return `<article class="bid-review-card">
        <div class="card-heading"><div><p class="card-kicker">BID #${escapeHtml(bid.id)} · ${escapeHtml(bid.status)}</p><h3>${escapeHtml(bid.supplierOrgName)}</h3></div>
          <strong>${escapeHtml(formatBudget(bid.amount))}</strong></div>
        <details class="opened-proposal"><summary>View opened technical proposal</summary><p>${escapeHtml(bid.technicalProposal)}</p></details>
        <form class="procurement-form" data-admin-evaluation-form>
          <input type="hidden" name="bidId" value="${escapeHtml(bid.id)}">
          <input type="hidden" name="evaluationId" value="${escapeHtml(evaluation?.id || "")}">
          <h4>${evaluation ? "Update evaluation" : "Score this bid"}</h4>
          <div class="score-grid">
            <div class="form-field"><label for="${technicalId}">Technical score (0–100)</label><input id="${technicalId}" name="technicalScore" type="number" min="0" max="100" step="0.01" value="${escapeHtml(evaluation?.technicalScore ?? "")}" required></div>
            <div class="form-field"><label for="${financialId}">Financial score (0–100)</label><input id="${financialId}" name="financialScore" type="number" min="0" max="100" step="0.01" value="${escapeHtml(evaluation?.financialScore ?? "")}" required></div>
            <div class="form-field"><label for="${qualifiedId}">Qualification</label><select id="${qualifiedId}" name="qualified" required>
              <option value="true" ${evaluation?.bidStatus === "QUALIFIED" ? "selected" : ""}>Qualified</option>
              <option value="false" ${evaluation && evaluation.bidStatus !== "QUALIFIED" ? "selected" : ""}>Disqualified</option>
            </select></div>
          </div>
          <div class="form-field"><label for="${remarksId}">Remarks</label><textarea id="${remarksId}" name="remarks" maxlength="2000" rows="3">${escapeHtml(evaluation?.remarks || "")}</textarea></div>
          <button class="button button-primary button-small" type="submit">${evaluation ? "Update score" : "Save score"}</button>
        </form>
      </article>`;
    }).join("");
    panel.innerHTML = `
      <div class="card-heading"><div><p class="card-kicker">${escapeHtml(tender.tenderCode || `TENDER #${escapeHtml(tender.id)}`)} · CLOSED</p><h2>${escapeHtml(tender.title)}</h2></div>
        <button class="button button-quiet button-small" type="button" data-admin-action="close-review">Close review</button></div>
      ${tenderStepperHtml(tender.status)}
      <p class="card-copy">Review each bid, save your scores, then compare the ranking and recommend an award.</p>
      <h3>Bid comparison</h3>
      <div class="table-wrap"><table class="data-table"><thead><tr><th>Rank</th><th>Supplier</th><th>Amount</th><th>Technical</th><th>Financial</th><th>Total</th><th>Award eligibility</th></tr></thead>
      <tbody>${scores || '<tr><td colspan="7">No active bids were returned.</td></tr>'}</tbody></table></div>
      <div class="bid-review-list">${bidMarkup || '<div class="empty-state">No active bids need evaluation.</div>'}</div>
      ${allEvaluated && eligible.length && ranking.progressStage !== "PENDING_APPROVAL" && !ranking.recommendedBidId ? `<form class="procurement-form recommendation-form" data-admin-recommend-form>
        <input type="hidden" name="tenderId" value="${escapeHtml(tender.id)}">
        <h3>Recommend an award</h3>
        <div class="score-grid">
          <div class="form-field"><label for="recommend-algorithm">Scoring method</label><select id="recommend-algorithm" name="algorithm" required>
            <option value="WEIGHTED_SCORE" ${ranking.algorithm === "WEIGHTED_SCORE" ? "selected" : ""}>Weighted score</option>
            <option value="LOWEST_PRICE" ${ranking.algorithm === "LOWEST_PRICE" ? "selected" : ""}>Lowest price</option>
            <option value="QCBS" ${ranking.algorithm === "QCBS" ? "selected" : ""}>QCBS</option></select></div>
          <div class="form-field"><label for="recommend-technical-weight">Technical weight (%)</label><input id="recommend-technical-weight" name="technicalWeight" type="number" min="0" max="100" step="0.01" value="${escapeHtml(technicalWeightValue)}"></div>
          <div class="form-field"><label for="recommend-financial-weight">Financial weight (%)</label><input id="recommend-financial-weight" name="financialWeight" type="number" min="0" max="100" step="0.01" value="${escapeHtml(financialWeightValue)}"></div>
          <div class="form-field"><label for="recommend-minimum-technical">Minimum technical score</label><input id="recommend-minimum-technical" name="minimumTechnicalScore" type="number" min="0" max="100" step="0.01" value="${escapeHtml(recommendationValues?.get("minimumTechnicalScore") ?? ranking.minimumTechnicalScore ?? 0)}"></div>
        </div>
        <div class="form-field"><label for="recommend-bid">Recommended qualified bid</label><select id="recommend-bid" name="recommendedBidId" required>${options}</select></div>
        <div class="form-field"><label for="recommend-comments">Comments (required when deviating from the top-ranked eligible bid)</label><textarea id="recommend-comments" name="comments" maxlength="2000" rows="3">${escapeHtml(recommendationValues?.get("comments") || "")}</textarea></div>
        <button class="button button-primary" type="submit">Submit award recommendation</button>
      </form>` : `<p class="card-note">${bids.length ? "Evaluate every active bid and ensure at least one is qualified before submitting a recommendation." : "No active bid is available for recommendation."}</p>`}
      <p class="tender-feedback" data-admin-review-feedback role="status" aria-live="polite" hidden></p>`;
  }

  function showBuyerPanel(panelName) {
    document.querySelectorAll("[data-buyer-panel]").forEach((panel) => {
      panel.hidden = panel.dataset.buyerPanel !== panelName;
    });
    document.querySelectorAll("[data-buyer-tab]").forEach((tab) => {
      tab.setAttribute("aria-selected", tab.dataset.buyerTab === panelName || (panelName === "detail" && tab.dataset.buyerTab === "list") ? "true" : "false");
    });
    if (panelName === "workflow") loadBuyerWorkflow();
  }

  function tenderLifecycleActions(tender) {
    return `
          ${tender.status === "DRAFT" ? `
            <button class="button button-outline button-small" type="button" data-tender-action="edit" data-tender-id="${escapeHtml(tender.id)}">Edit draft</button>
            <button class="button button-primary button-small" type="button" data-tender-action="publish" data-tender-id="${escapeHtml(tender.id)}">Publish</button>
            <button class="button button-danger button-small" type="button" data-tender-action="delete" data-tender-id="${escapeHtml(tender.id)}">Delete</button>` : ""}
          ${tender.status === "PUBLISHED" || tender.status === "CLOSED" ? `
            <button class="button button-outline button-small" type="button" data-tender-action="cancel" data-tender-id="${escapeHtml(tender.id)}">Cancel</button>` : ""}
          ${tender.status === "PUBLISHED" ? `
            <button class="button button-primary button-small" type="button" data-tender-action="close" data-tender-id="${escapeHtml(tender.id)}">Close</button>` : ""}`;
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
        ? `<button class="button button-primary button-small" type="button" data-tender-action="detail" data-tender-id="${escapeHtml(tender.id)}">Manage tender →</button>`
        : `<button class="button button-primary button-small" type="button" data-tender-action="public-detail" data-tender-id="${escapeHtml(tender.id)}">View opportunity →</button>`;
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
          ${deadlineBadgeHtml(tender)}
          <div class="tender-actions">${actions}</div>
        </article>`;
    }).join("");
  }

  function renderPublicResults() {
    const order = document.querySelector("#browse-sort")?.value || "deadline";
    const list = document.querySelector("[data-browse-list]");
    if (list) list.hidden = false;
    const detail = document.querySelector("[data-public-tender-detail]");
    if (detail) detail.hidden = true;
    const sorted = [...publicTenders].sort((a, b) => {
      if (order === "budget-asc") return Number(a.estimatedBudget || 0) - Number(b.estimatedBudget || 0);
      if (order === "budget-desc") return Number(b.estimatedBudget || 0) - Number(a.estimatedBudget || 0);
      const aOpen = a.status === "PUBLISHED" && a.biddingOpen === true;
      const bOpen = b.status === "PUBLISHED" && b.biddingOpen === true;
      if (aOpen !== bOpen) return aOpen ? -1 : 1;
      const aDeadline = Date.parse(a.submissionDeadline) || Infinity;
      const bDeadline = Date.parse(b.submissionDeadline) || Infinity;
      return aDeadline - bDeadline;
    });
    renderTenderCards(document.querySelector("[data-browse-list]"), sorted, false);
  }

  async function loadPublicTenders() {
    const container = document.querySelector("[data-browse-list]");
    const statusBadge = document.querySelector("[data-browse-status]");
    const feedback = document.querySelector("[data-browse-feedback]");
    if (!container) return;
    const searchSequence = ++publicSearchSequence;
    container.hidden = false;
    const detail = document.querySelector("[data-public-tender-detail]");
    if (detail) detail.hidden = true;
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

    if (minBudget && maxBudget && Number(minBudget) > Number(maxBudget)) {
      container.innerHTML = '<div class="empty-state tender-empty">Minimum budget must be less than or equal to maximum budget.</div>';
      if (statusBadge) statusBadge.textContent = "CHECK FILTERS";
      return;
    }
    try {
      const tenders = await request(`/api/tenders${params.size ? `?${params}` : ""}`);
      if (searchSequence !== publicSearchSequence) return;
      if (!Array.isArray(tenders)) throw new ApiError(200, "We could not read the tender list. Please try again.");
      publicTenders = tenders;
      renderPublicResults();
      const filters = [keyword ? `“${keyword}”` : "", statusValue ? statusValue.toLowerCase() : "", minBudget ? `from ${formatBudget(minBudget)}` : "", maxBudget ? `up to ${formatBudget(maxBudget)}` : "", openOnly ? "open for bidding" : ""].filter(Boolean);
      const summary = document.querySelector("[data-filter-summary]");
      if (summary) summary.textContent = `${tenders.length} ${tenders.length === 1 ? "opportunity" : "opportunities"} · ${filters.length ? filters.join(" · ") : "All public tenders"}`;
      if (statusBadge) statusBadge.textContent = `${tenders.length} RESULT${tenders.length === 1 ? "" : "S"}`;
      const openCount = tenders.filter((t) => t.status === "PUBLISHED" && t.biddingOpen).length;
      const closedOrAwarded = tenders.filter((t) => ["CLOSED", "AWARDED"].includes(t.status)).length;
      const totalBudget = tenders.reduce((sum, t) => sum + (Number(t.estimatedBudget) || 0), 0);
      renderMetrics("[data-browse-metrics]", [
        { label: "Matching tenders", value: tenders.length, sub: "In these search results" },
        { label: "Open for bidding", value: openCount, sub: "Accepting submissions" },
        { label: "Closed / Awarded", value: closedOrAwarded, sub: "Past bidding window" },
        { label: "Combined est. budget", value: formatBudget(totalBudget), sub: "Sum of visible tenders" }
      ]);
    } catch (error) {
      if (searchSequence !== publicSearchSequence) return;
      publicTenders = [];
      document.querySelector("[data-browse-metrics]").hidden = true;
      document.querySelector("[data-filter-summary]").textContent = "Results unavailable. Try your search again.";
      container.innerHTML = '<div class="empty-state tender-empty"><p>Public tenders could not be loaded.</p><button class="button button-outline" type="button" data-retry-search>Try again</button></div>';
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
      setTenderFeedback("buyer", "Sign in as a buyer to load tenders owned by your organization.", "error");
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
      const drafts = tenders.filter((t) => t.status === "DRAFT").length;
      const published = tenders.filter((t) => t.status === "PUBLISHED").length;
      const closedAwarded = tenders.filter((t) => ["CLOSED", "AWARDED"].includes(t.status)).length;
      renderMetrics("[data-buyer-metrics]", [
        { label: "Organization tenders", value: tenders.length, sub: "Owned by your buyer org" },
        { label: "Drafts", value: drafts, sub: "Editable before publish" },
        { label: "Published", value: published, sub: "Visible to suppliers" },
        { label: "Closed / Awarded", value: closedAwarded, sub: "Post-bidding stage" }
      ]);
    } catch (error) {
      if (container) container.innerHTML = '<div class="empty-state tender-empty">My tenders could not be loaded.</div>';
      setTenderFeedback("buyer", formatApiError(error), "error");
      document.querySelector("[data-buyer-status]").textContent = "LOAD FAILED";
    }
  }

  async function openTenderDetail(id, ownTender) {
    const panel = ownTender
      ? document.querySelector('[data-buyer-panel="detail"]')
      : document.querySelector("[data-public-tender-detail]");
    const detail = ownTender ? document.querySelector("[data-tender-detail]") : panel;
    if (ownTender) {
      showBuyerPanel("detail");
    } else {
      const browseList = document.querySelector("[data-browse-list]");
      if (browseList) browseList.hidden = true;
      if (panel) panel.hidden = false;
    }
    if (detail) detail.innerHTML = '<div class="loading-state">Loading tender details…</div>';

    try {
      const tender = await request(`/api/tenders/${encodeURIComponent(id)}`, ownTender ? { token: sessionToken } : {});
      if (detail) {
        detail.innerHTML = `
          <div class="card-heading tender-detail-heading">
            <div><p class="card-kicker">${escapeHtml(tender.tenderCode || "NO CODE")}</p><h2>${escapeHtml(tender.title)}</h2></div>
            <span class="status-badge status-${String(tender.status).toLowerCase()}">${escapeHtml(tender.status)}</span>
          </div>
          ${tenderStepperHtml(tender.status)}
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
            ${ownTender ? tenderLifecycleActions(tender) : ""}
            ${!ownTender && tender.status === "PUBLISHED" && tender.biddingOpen === true && !currentUser
              ? '<button class="button button-primary" type="button" data-public-bid-entry>Sign in to prepare a bid →</button>' : ""}
            ${!ownTender && tender.status === "PUBLISHED" && tender.biddingOpen === true && currentUser?.role === "SELLER"
              ? '<button class="button button-primary" type="button" data-public-bid-entry>Open supplier workspace to bid →</button>' : ""}
            ${ownTender ? '<button class="button button-outline" type="button" data-buyer-action="back-to-list">Back to my tenders</button>' : '<button class="button button-outline" type="button" data-buyer-action="back-to-browse">Back to public tenders</button>'}
          </div>`;
      }
    } catch (error) {
      if (detail) {
        const backAction = ownTender ? "back-to-list" : "back-to-browse";
        const backLabel = ownTender ? "Back to my tenders" : "Back to public tenders";
        detail.innerHTML = `<div class="empty-state tender-empty">Tender details could not be loaded.</div>
          <div class="tender-actions"><button class="button button-outline" type="button" data-buyer-action="${backAction}">${backLabel}</button></div>`;
      }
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
      setTenderFeedback("buyer", "Sign in as a buyer to manage tenders.", "error");
      return;
    }

    const formData = new FormData(form);
    const title = String(formData.get("title")).trim();
    const description = String(formData.get("description")).trim();
    const tenderCode = String(formData.get("tenderCode")).trim();
    const deadlineInput = String(formData.get("submissionDeadline"));
    const deadline = new Date(deadlineInput);
    const budget = String(formData.get("estimatedBudget")).trim();
    if (title.length < 3 || title.length > 255 || description.length < 10 || description.length > 10000
      || tenderCode.length > 64 || !Number.isFinite(deadline.getTime()) || deadline.getTime() <= Date.now()
      || !Number.isFinite(Number(budget)) || Number(budget) <= 0) {
      setTenderFeedback("buyer", "Check title (3–255 characters), description (10–10000), tender code (up to 64), future deadline, and positive estimated budget.", "error");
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
    if (action === "public-detail") return openTenderDetail(id, false);
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      showAuth("login", true);
      setFeedback("Sign in as a buyer to manage tenders.", "error");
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
      const successMessage = {
        publish: "Tender published successfully.",
        close: "Tender closed successfully.",
        cancel: "Tender cancelled successfully.",
        delete: "Tender deleted successfully."
      }[action];
      setTenderFeedback("buyer", successMessage, "success");
      showBuyerPanel("list");
      await loadOwnTenders();
    } catch (error) {
      setTenderFeedback("buyer", formatApiError(error), "error");
    }
  }

  function showSellerBidForm(container, tender, bid) {
    const template = document.querySelector("#seller-bid-form-template");
    if (!template || !container) return;
    const form = template.content.firstElementChild.cloneNode(true);
    form.elements.tenderId.value = tender.id;
    form.elements.bidId.value = bid?.id || "";
    form.elements.amount.value = bid?.amount ?? "";
    form.elements.amount.max = tender.estimatedBudget;
    form.elements.technicalProposal.value = bid?.technicalProposal || "";
    const title = form.querySelector("[data-bid-form-title]");
    if (title) title.textContent = `${bid ? "Edit your sealed bid for" : "Prepare a sealed bid for"} ${tender.tenderCode || tender.title}`;
    form.querySelector('[type="submit"]').textContent = bid ? "Save bid changes" : "Submit sealed bid";
    const amount = form.elements.amount;
    const proposal = form.elements.technicalProposal;
    const suffix = String(tender.id).replace(/[^a-zA-Z0-9_-]/g, "");
    amount.id = `seller-bid-amount-${suffix}`;
    proposal.id = `seller-bid-proposal-${suffix}`;
    form.querySelector('label[for="seller-bid-amount"]').htmlFor = amount.id;
    form.querySelector('label[for="seller-bid-proposal"]').htmlFor = proposal.id;
    form.dataset.maxBudget = String(tender.estimatedBudget);
    container.replaceChildren(form);
    container.hidden = false;
  }

  async function startSellerBid(tenderId) {
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      showAuth("login", true);
      setFeedback("Sign in as a Seller to prepare a bid.", "error");
      return;
    }
    try {
      const tender = await request(`/api/tenders/${encodeURIComponent(tenderId)}`);
      if (tender.status !== "PUBLISHED" || tender.biddingOpen !== true) {
        setTenderFeedback("seller", "Bids can only be prepared while the tender is published and open.", "error");
        return;
      }
      const container = document.querySelector(`[data-seller-bid-editor="${CSS.escape(String(tenderId))}"]`);
      showSellerBidForm(container, tender, null);
    } catch (error) {
      setTenderFeedback("seller", formatApiError(error), "error");
    }
  }

  async function submitSellerBid(event) {
    event.preventDefault();
    const form = event.target.closest("[data-seller-bid-form]");
    if (!form) return;
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      setTenderFeedback("seller", "Sign in as a supplier to submit or edit a bid.", "error");
      return;
    }
    if (!form.checkValidity()) {
      form.reportValidity();
      return;
    }
    const amount = Number(form.elements.amount.value);
    const maxBudget = Number(form.dataset.maxBudget);
    const technicalProposal = form.elements.technicalProposal.value.trim();
    if (!Number.isFinite(amount) || amount <= 0 || amount > maxBudget || technicalProposal.length < 10) {
      setTenderFeedback("seller", `Enter a positive bid amount no greater than ${formatBudget(maxBudget)} and a technical proposal of at least 10 characters.`, "error");
      return;
    }
    const bidId = form.elements.bidId.value;
    const body = bidId
      ? { amount, technicalProposal }
      : { tenderId: Number(form.elements.tenderId.value), amount, technicalProposal };
    const button = form.querySelector('[type="submit"]');
    const originalLabel = button.textContent;
    button.disabled = true;
    button.textContent = bidId ? "Saving…" : "Submitting…";
    try {
      const bid = await request(bidId ? `/api/bids/${encodeURIComponent(bidId)}` : "/api/bids", {
        method: bidId ? "PUT" : "POST",
        token: sessionToken,
        body
      });
      if (!bid || typeof bid.id !== "number") throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      setTenderFeedback("seller", bidId ? "Your bid was updated." : "Your sealed bid was submitted.", "success");
      await loadSellerBids();
      if (!bidId) await loadSellerTenders();
      const editor = form.closest("[data-seller-bid-editor]");
      if (editor) editor.hidden = true;
    } catch (error) {
      setTenderFeedback("seller", formatApiError(error), "error");
    } finally {
      button.disabled = false;
      button.textContent = originalLabel;
    }
  }

  async function sellerBidAction(action, id) {
    if (!currentUser || currentUser.role !== "SELLER" || !sessionToken) {
      showAuth("login", true);
      setFeedback("Sign in as a Seller to manage your bids.", "error");
      return;
    }
    if (action === "start-bid") {
      return startSellerBid(id);
    }
    if (action === "cancel-edit") {
      await Promise.all([loadSellerBids(), loadSellerTenders()]);
      return;
    }
    const bid = sellerBids.find((item) => String(item.id) === String(id));
    if (!bid) {
      setTenderFeedback("seller", "That submission is not in your own-bid list. Refresh and try again.", "error");
      return;
    }
    if (action === "view-award") {
      try {
        const award = await request(`/api/awards/tender/${encodeURIComponent(bid.tenderId)}`, { token: sessionToken });
        if (!award || award.tenderId !== bid.tenderId) throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
        const result = document.querySelector(`[data-seller-award-result="${CSS.escape(String(bid.id))}"]`);
        if (result) {
          result.innerHTML = awardCard(award);
          result.hidden = false;
        }
      } catch (error) {
        setTenderFeedback("seller", formatApiError(error), "error");
      }
      return;
    }
    if (action === "edit-bid") {
      const card = document.querySelector(`[data-bid-id="${CSS.escape(String(id))}"]`)?.closest(".tender-card");
      if (card) {
        try {
          const tender = await request(`/api/tenders/${encodeURIComponent(bid.tenderId)}`);
          if (tender.status !== "PUBLISHED" || tender.biddingOpen !== true) {
            setTenderFeedback("seller", "This tender is no longer open for bid changes.", "error");
            return;
          }
          showSellerBidForm(card, tender, bid);
        } catch (error) {
          setTenderFeedback("seller", formatApiError(error), "error");
        }
      }
      return;
    }
    if (action === "withdraw-bid") {
      if (bid.status !== "SUBMITTED") {
        setTenderFeedback("seller", "Only an active submitted bid can be withdrawn.", "error");
        return;
      }
      if (!window.confirm(`Withdraw your bid for ${bid.tenderTitle || `tender #${bid.tenderId}`}?`)) return;
      try {
        await request(`/api/bids/${encodeURIComponent(bid.id)}`, { method: "DELETE", token: sessionToken });
        setTenderFeedback("seller", "Your bid was withdrawn.", "success");
        await loadSellerBids();
      } catch (error) {
        setTenderFeedback("seller", formatApiError(error), "error");
      }
    }
  }

  function parseScoreForm(form) {
    if (!form.checkValidity()) {
      form.reportValidity();
      return null;
    }
    const technicalScore = Number(form.elements.technicalScore.value);
    const financialScore = Number(form.elements.financialScore.value);
    if (![technicalScore, financialScore].every((value) => Number.isFinite(value) && value >= 0 && value <= 100)) {
      setTenderFeedback("admin", "Technical and financial scores must be between 0 and 100.", "error");
      return null;
    }
    return {
      technicalScore,
      financialScore,
      qualified: form.elements.qualified.value === "true",
      remarks: form.elements.remarks.value.trim() || null
    };
  }

  async function submitAdminEvaluation(event) {
    event.preventDefault();
    const form = event.target.closest("[data-admin-evaluation-form]");
    if (!form) return;
    if (!currentUser || currentUser.role !== "ADMIN" || !sessionToken || !adminTender) {
      setTenderFeedback("admin", "Sign in as an evaluator to record evaluations.", "error");
      return;
    }
    const body = parseScoreForm(form);
    if (!body) return;
    const evaluationId = form.elements.evaluationId.value;
    if (!evaluationId) body.bidId = Number(form.elements.bidId.value);
    const button = form.querySelector('[type="submit"]');
    const originalLabel = button.textContent;
    button.disabled = true;
    button.textContent = "Saving…";
    try {
      const result = await request(evaluationId
        ? `/api/evaluations/${encodeURIComponent(evaluationId)}`
        : "/api/evaluations", {
        method: evaluationId ? "PUT" : "POST",
        token: sessionToken,
        body
      });
      if (!result || typeof result.id !== "number") throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      if (await openAdminReview(adminTender.id)) setTenderFeedback("admin", "Evaluation saved.", "success");
    } catch (error) {
      setTenderFeedback("admin", formatApiError(error), "error");
    } finally {
      button.disabled = false;
      button.textContent = originalLabel;
    }
  }

  function adminRankingQuery(form) {
    const params = new URLSearchParams();
    params.set("algorithm", form.elements.algorithm.value);
    ["technicalWeight", "financialWeight", "minimumTechnicalScore"].forEach((key) => {
      const value = form.elements[key].value.trim();
      if (value) params.set(key, value);
    });
    return params;
  }

  async function refreshAdminRanking(form) {
    if (!adminTender || !sessionToken) return;
    const technicalWeight = Number(form.elements.technicalWeight.value);
    const financialWeight = Number(form.elements.financialWeight.value);
    if (form.elements.algorithm.value !== "LOWEST_PRICE"
      && (!Number.isFinite(technicalWeight) || !Number.isFinite(financialWeight)
        || Math.abs(technicalWeight + financialWeight - 100) > 0.01)) {
      setTenderFeedback("admin", "Technical and financial weights must sum to 100% before recalculating the ranking.", "error");
      return;
    }
    const button = form.querySelector('[type="submit"]');
    const originalLabel = button.textContent;
    button.disabled = true;
    button.textContent = "Updating ranking…";
    try {
      const ranking = await request(`/api/evaluations/tender/${encodeURIComponent(adminTender.id)}/ranking?${adminRankingQuery(form)}`, { token: sessionToken });
      if (!ranking || !Array.isArray(ranking.rankings)) throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      const [bids, evaluations] = await Promise.all([
        request(`/api/bids/tender/${encodeURIComponent(adminTender.id)}`, { token: sessionToken }),
        request(`/api/evaluations/tender/${encodeURIComponent(adminTender.id)}`, { token: sessionToken })
      ]);
      renderAdminReview(document.querySelector("[data-admin-review]"), adminTender, bids, evaluations, ranking);
    } catch (error) {
      setTenderFeedback("admin", formatApiError(error), "error");
    } finally {
      button.disabled = false;
      button.textContent = originalLabel;
    }
  }

  async function submitAdminRecommendation(event) {
    event.preventDefault();
    const form = event.target.closest("[data-admin-recommend-form]");
    if (!form) return;
    if (!currentUser || currentUser.role !== "ADMIN" || !sessionToken || !adminTender) {
      setTenderFeedback("admin", "Sign in as an evaluator to submit a recommendation.", "error");
      return;
    }
    if (!form.checkValidity()) {
      form.reportValidity();
      return;
    }
    const technicalWeight = Number(form.elements.technicalWeight.value);
    const financialWeight = Number(form.elements.financialWeight.value);
    const minimumTechnicalScore = Number(form.elements.minimumTechnicalScore.value);
    if (![technicalWeight, financialWeight, minimumTechnicalScore].every((value) => Number.isFinite(value) && value >= 0 && value <= 100)) {
      setTenderFeedback("admin", "Scoring weights and the minimum technical score must be between 0 and 100.", "error");
      return;
    }
    if (form.elements.algorithm.value !== "LOWEST_PRICE"
      && Math.abs(technicalWeight + financialWeight - 100) > 0.01) {
      setTenderFeedback("admin", "Technical and financial weights must sum to 100%.", "error");
      return;
    }
    const body = {
      tenderId: adminTender.id,
      recommendedBidId: Number(form.elements.recommendedBidId.value),
      algorithm: form.elements.algorithm.value,
      technicalWeight,
      financialWeight,
      minimumTechnicalScore,
      comments: form.elements.comments.value.trim() || null
    };
    const button = form.querySelector('[type="submit"]');
    button.disabled = true;
    button.textContent = "Submitting…";
    try {
      const recommendation = await request("/api/approvals", { method: "POST", token: sessionToken, body });
      if (!recommendation || recommendation.tenderId !== adminTender.id) {
        throw new ApiError(201, "We could not confirm the response. Please refresh and try again.");
      }
      setTenderFeedback("admin", "Award recommendation submitted for Buyer approval.", "success");
      await loadAdminQueue();
      await openAdminReview(adminTender.id);
    } catch (error) {
      setTenderFeedback("admin", formatApiError(error), "error");
    } finally {
      button.disabled = false;
      button.textContent = "Submit award recommendation";
    }
  }

  async function submitBuyerDecision(event) {
    if (!event.target.matches("[data-buyer-decision-form]")) return;
    event.preventDefault();
    const form = event.target;
    if (!currentUser || currentUser.role !== "BUYER" || !sessionToken) {
      setTenderFeedback("buyer-workflow", "Sign in as a buyer to approve or reject recommendations.", "error");
      return;
    }
    const submitter = event.submitter;
    const action = submitter?.dataset.decision;
    if (action !== "approve" && action !== "reject") {
      setTenderFeedback("buyer-workflow", "Choose whether to approve or return/reject this recommendation.", "error");
      return;
    }
    const tenderId = form.elements.tenderId.value;
    const comments = form.elements.comments.value.trim();
    if (action === "reject" && !comments) {
      form.elements.comments.setCustomValidity("Comments are required when returning or rejecting a recommendation.");
      form.elements.comments.reportValidity();
      form.elements.comments.setCustomValidity("");
      return;
    }
    const button = submitter;
    button.disabled = true;
    try {
      const result = await request(`/api/approvals/${encodeURIComponent(tenderId)}/${action}`, {
        method: "POST",
        token: sessionToken,
        body: action === "approve"
          ? (comments ? { comments } : undefined)
          : { decision: form.elements.decision.value, comments }
      });
      if (!result || result.tenderStatus !== (action === "approve" ? "AWARDED" : "CLOSED")) {
        throw new ApiError(200, "We could not confirm the response. Please refresh and try again.");
      }
      setTenderFeedback("buyer-workflow", action === "approve"
        ? "Recommendation approved and contract awarded."
        : "Recommendation decision recorded.", "success");
      const panel = document.querySelector("[data-buyer-approval-detail]");
      if (panel) panel.hidden = true;
      await Promise.all([loadBuyerWorkflow(), loadOwnTenders()]);
    } catch (error) {
      setTenderFeedback("buyer-workflow", formatApiError(error), "error");
    } finally {
      button.disabled = false;
    }
  }

  navigationButtons.forEach((button) => {
    button.addEventListener("click", () => {
      showView(button.dataset.view, true);
    });
  });

  document.querySelector("[data-home-search]")?.addEventListener("submit", (event) => {
    event.preventDefault();
    document.querySelector("[data-browse-form]").reset();
    document.querySelector("#browse-keyword").value = document.querySelector("#home-keyword").value.trim();
    showView("browse", true);
  });
  document.querySelector("[data-browse-form]")?.addEventListener("submit", (event) => {
    event.preventDefault();
    loadPublicTenders();
  });
  document.querySelector("[data-clear-search]")?.addEventListener("click", () => {
    document.querySelector("[data-browse-form]").reset();
    loadPublicTenders();
  });
  document.querySelector("#browse-sort")?.addEventListener("change", renderPublicResults);
  document.querySelectorAll("[data-local-tab]").forEach((tab) => {
    tab.addEventListener("click", () => {
      const group = tab.dataset.localTab.split("-")[0];
      document.querySelectorAll(`[data-local-tab^="${group}-"]`).forEach((item) => { item.setAttribute("aria-selected", String(item === tab)); item.tabIndex = item === tab ? 0 : -1; });
      document.querySelectorAll(`[data-local-panel^="${group}-"]`).forEach((panel) => { panel.hidden = panel.dataset.localPanel !== tab.dataset.localTab; });
    });
  });
  document.querySelectorAll('[role="tablist"]').forEach((tablist) => {
    tablist.addEventListener("keydown", (event) => {
      if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key)) return;
      const tabs = [...tablist.querySelectorAll('button')];
      const current = tabs.indexOf(document.activeElement);
      if (current < 0) return;
      event.preventDefault();
      const next = event.key === "Home" ? 0 : event.key === "End" ? tabs.length - 1 : (current + (event.key === "ArrowRight" ? 1 : -1) + tabs.length) % tabs.length;
      tabs[next].focus();
      tabs[next].click();
    });
  });

  document.querySelector('[data-action="load-own-tenders"]')?.addEventListener("click", loadOwnTenders);
  document.querySelector("[data-tender-form]")?.addEventListener("submit", submitTenderForm);
  document.querySelector('[data-buyer-action="new-tender"]')?.addEventListener("click", startTenderCreate);
  document.querySelector('[data-buyer-action="cancel-form"]')?.addEventListener("click", () => showBuyerPanel("list"));

  document.querySelectorAll("[data-buyer-tab]").forEach((tab) => {
    tab.addEventListener("click", () => {
      if (tab.dataset.buyerTab === "create") startTenderCreate();
      else showBuyerPanel(tab.dataset.buyerTab);
    });
  });

  document.addEventListener("click", (event) => {
    if (event.target.closest("[data-retry-search]")) loadPublicTenders();
    if (event.target.closest("[data-public-bid-entry]")) {
      if (currentUser?.role === "SELLER") showView("seller", true);
      else if (!currentUser) {
        showAuth("login", true);
        setFeedback("Sign in with a supplier account to prepare your bid. New here? Create a supplier account to get started.", "info");
      }
    }
    const tenderActionButton = event.target.closest("[data-tender-action]");
    if (tenderActionButton) {
      tenderAction(tenderActionButton.dataset.tenderAction, tenderActionButton.dataset.tenderId);
    }
    const buyerActionButton = event.target.closest("[data-buyer-action]");
    if (buyerActionButton) {
      if (buyerActionButton.dataset.buyerAction === "back-to-list") showBuyerPanel("list");
      if (buyerActionButton.dataset.buyerAction === "back-to-browse") {
        const browseList = document.querySelector("[data-browse-list]");
        const publicDetail = document.querySelector("[data-public-tender-detail]");
        if (browseList) browseList.hidden = false;
        if (publicDetail) publicDetail.hidden = true;
        showView("browse", true);
      }
      if (buyerActionButton.dataset.buyerAction === "review-approval") reviewBuyerApproval(buyerActionButton.dataset.tenderId);
      if (buyerActionButton.dataset.buyerAction === "close-approval") {
        const approvalPanel = document.querySelector("[data-buyer-approval-detail]");
        if (approvalPanel) approvalPanel.hidden = true;
      }
    }
    const sellerActionButton = event.target.closest("[data-seller-action]");
    if (sellerActionButton) sellerBidAction(sellerActionButton.dataset.sellerAction,
      sellerActionButton.dataset.bidId || sellerActionButton.dataset.tenderId);
    const adminActionButton = event.target.closest("[data-admin-action]");
    if (adminActionButton?.dataset.adminAction === "review") openAdminReview(adminActionButton.dataset.tenderId);
    if (adminActionButton?.dataset.adminAction === "close-review") {
      const review = document.querySelector("[data-admin-review]");
      if (review) review.hidden = true;
      adminTender = null;
    }
    if (event.target.closest('[data-action="load-seller-tenders"]')) loadSellerTenders();
    if (event.target.closest('[data-action="load-seller-bids"]')) loadSellerBids();
    if (event.target.closest('[data-action="load-seller-awards"]')) loadSellerAwards();
    if (event.target.closest('[data-action="load-admin-queue"]')) loadAdminQueue();
    if (event.target.closest('[data-action="load-admin-awards"]')) loadAdminAwards();
  });

  document.addEventListener("submit", (event) => {
    if (event.target.matches("[data-seller-bid-form]")) submitSellerBid(event);
    if (event.target.matches("[data-admin-evaluation-form]")) submitAdminEvaluation(event);
    if (event.target.matches("[data-admin-recommend-form]")) submitAdminRecommendation(event);
    if (event.target.matches("[data-buyer-decision-form]")) submitBuyerDecision(event);
  });

  document.addEventListener("change", (event) => {
    const recommendationForm = event.target.closest("[data-admin-recommend-form]");
    if (recommendationForm && ["algorithm", "technicalWeight", "financialWeight", "minimumTechnicalScore"].includes(event.target.name)) {
      refreshAdminRanking(recommendationForm);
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
      if (!requestInProgress) showAuth(button.dataset.authMode, !button.hasAttribute("data-auth-tab"));
    });
  });

  roleInput.addEventListener("change", updateCompanyField);
  registerForm.addEventListener("submit", handleRegistration);
  loginForm.addEventListener("submit", handleLogin);
  document.querySelector('[data-action="logout"]').addEventListener("click", handleLogout);
  updateCompanyField();
  loadOverviewSnapshot();
})();
