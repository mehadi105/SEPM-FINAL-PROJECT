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
    const defaults = {
      400: "Some information is missing or invalid. Review the form and try again.",
      401: path === "/api/auth/me"
        ? "Your session could not be verified. Please sign in again."
        : path === "/api/auth/logout"
          ? "The session token was not accepted. You have been signed out locally."
          : "The email or password was not accepted.",
      403: "Access denied. Public registration is limited to Buyer and Seller accounts.",
      409: "An account with this email already exists.",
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
    const isSeller = roleInput && roleInput.value === "SELLER";
    if (companyField) companyField.hidden = !isSeller;
    if (companyInput) {
      companyInput.required = Boolean(isSeller);
      if (!isSeller) companyInput.value = "";
    }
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
      if (roleInput.value === "SELLER" && !companyInput.value.trim()) {
        companyInput.setCustomValidity("Company name is required for Seller accounts.");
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
      companyName: role === "SELLER" ? String(formData.get("companyName")).trim() : null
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

  navigationButtons.forEach((button) => {
    button.addEventListener("click", () => {
      showView(button.dataset.view, true);
    });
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
