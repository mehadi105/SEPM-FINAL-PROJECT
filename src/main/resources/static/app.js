(() => {
  const navigationButtons = document.querySelectorAll("[data-view]");
  const panels = document.querySelectorAll("[data-view-panel]");
  const status = document.querySelector(".view-status");
  const panelNames = {
    overview: "Overview",
    buyer: "Buyer workspace",
    seller: "Seller workspace",
    admin: "Admin workspace"
  };

  function showView(viewName, moveFocus) {
    const activePanel = document.querySelector(`[data-view-panel="${viewName}"]`);
    if (!activePanel) return;

    panels.forEach((panel) => {
      panel.hidden = panel !== activePanel;
    });

    navigationButtons.forEach((button) => {
      const selected = button.dataset.view === viewName;
      button.classList.toggle("is-active", selected && button.classList.contains("nav-link"));

      if (button.classList.contains("nav-link")) {
        if (selected) {
          button.setAttribute("aria-current", "page");
        } else {
          button.removeAttribute("aria-current");
        }
      }
    });

    if (status) {
      status.textContent = `${panelNames[viewName]} selected. This preview does not connect to live services.`;
    }

    if (moveFocus) {
      const heading = activePanel.querySelector("h1");
      if (heading) {
        heading.setAttribute("tabindex", "-1");
        heading.focus();
      }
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
})();
