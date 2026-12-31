const state = {
  data: null,
  activeMapId: null,
  filter: "all",
  view: "dependencies",
  etag: null,
  dialogTicket: null,
};

const elements = {
  sync: document.querySelector(".sync"),
  syncLabel: document.querySelector("#sync-label"),
  mapTitle: document.querySelector("#map-title"),
  mapPath: document.querySelector("#map-path"),
  switcher: document.querySelector("#map-switcher"),
  destination: document.querySelector("#destination"),
  board: document.querySelector("#map-board"),
  trailView: document.querySelector("#trail-view"),
  trail: document.querySelector("#ticket-trail"),
  emptyBoard: document.querySelector("#empty-board"),
  dependencyView: document.querySelector("#dependency-view"),
  dependencyCanvas: document.querySelector("#dependency-canvas"),
  dependencyEdges: document.querySelector("#dependency-edges"),
  dependencyLines: document.querySelector("#dependency-lines"),
  dependencyNodes: document.querySelector("#dependency-nodes"),
  dependencyHelp: document.querySelector("#dependency-help"),
  dialog: document.querySelector("#issue-dialog"),
  dialogTitle: document.querySelector("#dialog-title"),
  dialogMeta: document.querySelector("#dialog-meta"),
  dialogStatus: document.querySelector("#dialog-status"),
  dialogBody: document.querySelector("#dialog-body"),
  dialogPath: document.querySelector("#dialog-path"),
  closeDialog: document.querySelector("#close-dialog"),
  copyPath: document.querySelector("#copy-path"),
};

const countElements = {
  ready: document.querySelector("#count-ready"),
  claimed: document.querySelector("#count-claimed"),
  blocked: document.querySelector("#count-blocked"),
  resolved: document.querySelector("#count-resolved"),
};

function escapeHtml(value) {
  return String(value)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#039;");
}

function safeHref(value) {
  try {
    const url = new URL(value, window.location.href);
    return ["http:", "https:"].includes(url.protocol) ? url.href : null;
  } catch {
    return null;
  }
}

function inlineMarkdown(value, sourcePath) {
  const tokens = [];
  const hold = (html) => {
    const index = tokens.push(html) - 1;
    return `\u0000${index}\u0000`;
  };

  let text = escapeHtml(value);
  text = text.replace(/`([^`]+)`/g, (_, code) => hold(`<code>${code}</code>`));
  text = text.replace(/\[([^\]]+)\]\(([^)]+)\)/g, (_, label, href) => {
    if (!/^[a-z][a-z\d+.-]*:/i.test(href) && !href.startsWith("//")) {
      const path = new URL(href, `http://tracker.local/${sourcePath}`).pathname.slice(1);
      const map = state.data?.maps.find((item) => item.path === path || item.tickets.some((ticket) => ticket.path === path));
      if (!map) return label;
      const ticket = map.tickets.find((item) => item.path === path);
      return hold(`<a href="#" data-map-id="${escapeHtml(map.id)}"${ticket ? ` data-ticket-number="${escapeHtml(ticket.number)}"` : ""}>${label}</a>`);
    }
    const safe = safeHref(href);
    return safe ? hold(`<a href="${escapeHtml(safe)}" target="_blank" rel="noreferrer">${label}</a>`) : label;
  });
  text = text.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
  text = text.replace(/(^|[^\w])_([^_]+)_(?=[^\w]|$)/g, "$1<em>$2</em>");
  return text.replace(/\u0000(\d+)\u0000/g, (_, index) => tokens[Number(index)]);
}

function markdownToHtml(markdown, sourcePath) {
  const lines = markdown.replaceAll("\r\n", "\n").split("\n");
  const output = [];
  let paragraph = [];
  let listType = null;
  let inCode = false;
  let codeLines = [];

  const flushParagraph = () => {
    if (!paragraph.length) return;
    output.push(`<p>${inlineMarkdown(paragraph.join(" "), sourcePath)}</p>`);
    paragraph = [];
  };
  const closeList = () => {
    if (!listType) return;
    output.push(`</${listType}>`);
    listType = null;
  };
  const openList = (type) => {
    if (listType === type) return;
    closeList();
    output.push(`<${type}>`);
    listType = type;
  };

  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index];
    if (line.startsWith("```")) {
      flushParagraph();
      closeList();
      if (inCode) {
        output.push(`<pre><code>${escapeHtml(codeLines.join("\n"))}</code></pre>`);
        codeLines = [];
      }
      inCode = !inCode;
      continue;
    }
    if (inCode) {
      codeLines.push(line);
      continue;
    }

    const heading = line.match(/^(#{1,3})\s+(.+)$/);
    if (heading) {
      flushParagraph();
      closeList();
      const level = heading[1].length;
      output.push(`<h${level}>${inlineMarkdown(heading[2], sourcePath)}</h${level}>`);
      continue;
    }

    if (line.startsWith("|") && lines[index + 1]?.match(/^\|?\s*:?-+/)) {
      flushParagraph();
      closeList();
      const rows = [];
      while (index < lines.length && lines[index].startsWith("|")) {
        rows.push(lines[index]);
        index += 1;
      }
      index -= 1;
      const cells = (row) => row.replace(/^\||\|$/g, "").split("|").map((cell) => cell.trim());
      const header = cells(rows[0]);
      output.push("<table><thead><tr>");
      for (const cell of header) output.push(`<th>${inlineMarkdown(cell, sourcePath)}</th>`);
      output.push("</tr></thead><tbody>");
      for (const row of rows.slice(2)) {
        output.push("<tr>");
        for (const cell of cells(row)) output.push(`<td>${inlineMarkdown(cell, sourcePath)}</td>`);
        output.push("</tr>");
      }
      output.push("</tbody></table>");
      continue;
    }

    const unordered = line.match(/^\s*[-*]\s+(.+)$/);
    const ordered = line.match(/^\s*\d+\.\s+(.+)$/);
    if (unordered || ordered) {
      flushParagraph();
      openList(unordered ? "ul" : "ol");
      output.push(`<li>${inlineMarkdown((unordered || ordered)[1], sourcePath)}</li>`);
      continue;
    }

    const quote = line.match(/^>\s?(.*)$/);
    if (quote) {
      flushParagraph();
      closeList();
      output.push(`<blockquote>${inlineMarkdown(quote[1], sourcePath)}</blockquote>`);
      continue;
    }

    if (!line.trim()) {
      flushParagraph();
      closeList();
      continue;
    }

    closeList();
    paragraph.push(line.trim());
  }

  flushParagraph();
  closeList();
  return output.join("");
}

function activeMap() {
  const preferred = state.data?.maps.find((map) => map.id === "homehq-v1");
  return state.data?.maps.find((map) => map.id === state.activeMapId) ?? preferred ?? state.data?.maps[0] ?? null;
}

function updateSync(label, error = false, refreshed = false) {
  elements.syncLabel.textContent = label;
  elements.sync.classList.toggle("is-error", error);
  elements.sync.classList.remove("is-refreshed");
  void elements.sync.offsetWidth;
  elements.sync.classList.toggle("is-refreshed", refreshed);
}

function renderMapPicker(maps) {
  elements.switcher.replaceChildren(
    ...maps.map((map) => {
      const button = document.createElement("button");
      button.type = "button";
      button.textContent = map.title === "HomeHQ v1 delivery map"
        ? "HomeHQ v1"
        : map.title.startsWith("HomeHQ Calendar")
          ? "Calendar v1"
          : map.title;
      button.dataset.mapId = map.id;
      button.setAttribute("aria-current", map.id === state.activeMapId ? "page" : "false");
      return button;
    }),
  );
}

function ticketButton(ticket) {
  const item = document.createElement("li");
  item.className = "ticket-stop";
  item.dataset.group = ticket.group;

  const button = document.createElement("button");
  button.type = "button";
  button.className = "ticket-button";
  button.dataset.ticketNumber = ticket.number;
  button.dataset.group = ticket.group;
  button.innerHTML = `
    <span class="ticket-number">Ticket ${escapeHtml(ticket.number)} · ${escapeHtml(ticket.status)}</span>
    <span class="ticket-title">${escapeHtml(ticket.title)}</span>
    <span class="ticket-summary">${escapeHtml(ticket.summary)}</span>
    <span class="ticket-type">${escapeHtml(ticket.type)}</span>
  `;
  item.append(button);
  return item;
}

function dependencyTicketNumber(ticket) {
  return Number.parseInt(ticket.number, 10);
}

function dependencyLevels(tickets, outsideLevels = new Map()) {
  const byNumber = new Map(tickets.map((ticket) => [ticket.number, ticket]));
  const levels = new Map();
  const visit = (ticket, trail = new Set()) => {
    if (levels.has(ticket.number)) return levels.get(ticket.number);
    if (trail.has(ticket.number)) return 0;
    const nextTrail = new Set(trail).add(ticket.number);
    const blockers = ticket.blockedBy.map((number) => byNumber.get(number)).filter((blocker) => blocker !== undefined);
    const external = ticket.blockedBy
      .map((number) => outsideLevels.get(number))
      .filter((level) => level !== undefined);
    const level = Math.max(
      external.length ? Math.max(...external) + 1 : 0,
      blockers.length ? Math.max(...blockers.map((blocker) => visit(blocker, nextTrail))) + 1 : 0,
    );
    levels.set(ticket.number, level);
    return level;
  };
  for (const ticket of tickets) visit(ticket);
  return levels;
}

function placeDependencyLevels(tickets, levels, layout) {
  const byLevel = new Map();
  for (const ticket of tickets) {
    const level = levels.get(ticket.number) ?? 0;
    byLevel.set(level, [...(byLevel.get(level) ?? []), ticket]);
  }
  const maxRows = Math.max(1, ...Array.from(byLevel.values(), (items) => items.length));
  const height = layout.padY * 2 + maxRows * layout.nodeHeight + (maxRows - 1) * layout.rowGap;
  const positions = new Map();
  for (const [level, items] of byLevel) {
    const offsetY = (height - (items.length * layout.nodeHeight + (items.length - 1) * layout.rowGap)) / 2;
    items.forEach((ticket, row) => {
      positions.set(ticket.number, {
        x: layout.padX + level * (layout.nodeWidth + layout.columnGap),
        y: offsetY + row * (layout.nodeHeight + layout.rowGap),
      });
    });
  }
  return { positions, height, maxLevel: Math.max(0, ...levels.values()) };
}

function dependencyEdgePath(start, end, layout) {
  const x1 = start.x + layout.nodeWidth;
  const y1 = start.y + layout.nodeHeight / 2;
  const x2 = end.x;
  const y2 = end.y + layout.nodeHeight / 2;
  const bend = Math.max(24, (x2 - x1) / 2);
  return { path: `M ${x1} ${y1} C ${x1 + bend} ${y1}, ${x2 - bend} ${y2}, ${x2} ${y2}` };
}

function selectedDependencyEdges(tickets, visible, positions) {
  const byNumber = new Map(tickets.map((ticket) => [ticket.number, ticket]));
  const edges = [];
  const seen = new Set();
  const visit = (ticket) => {
    for (const blockerNumber of ticket.blockedBy) {
      const blocker = byNumber.get(blockerNumber);
      if (!blocker) continue;
      visit(blocker);
      if (seen.has(`${blockerNumber}-${ticket.number}`)) continue;
      seen.add(`${blockerNumber}-${ticket.number}`);
      const start = positions.get(blockerNumber);
      const end = positions.get(ticket.number);
      if (start && end) {
        edges.push({ blocker, dependent: ticket, start, end, muted: !visible.has(blockerNumber) && !visible.has(ticket.number) });
      }
    }
  };
  for (const ticket of tickets.filter((item) => visible.has(item.number))) visit(ticket);
  return edges;
}

function renderDependencyGraph(map) {
  const tickets = [...map.tickets].sort((left, right) => dependencyTicketNumber(left) - dependencyTicketNumber(right));
  const visible = new Set(
    tickets
      .filter((ticket) => state.filter === "all" || ticket.group === state.filter)
      .map((ticket) => ticket.number),
  );
  const scroll = document.querySelector("#dependency-scroll");
  scroll.hidden = visible.size === 0;
  elements.dependencyHelp.classList.toggle("is-empty", visible.size === 0);
  if (!visible.size) {
    elements.dependencyHelp.textContent = `No ${state.filter} tickets in this map. Select All to show the full graph.`;
    return;
  }
  const layout = { nodeWidth: 184, nodeHeight: 72, columnGap: 56, rowGap: 36, padX: 28, padY: 36 };
  const fullLevels = dependencyLevels(tickets);
  const full = placeDependencyLevels(tickets, fullLevels, layout);
  const positions = full.positions;
  const rows = full.height;
  const selectedEdges = state.filter === "all"
    ? tickets.flatMap((ticket) => ticket.blockedBy.flatMap((blocker) => {
      const start = positions.get(blocker);
      const end = positions.get(ticket.number);
      return start && end ? [{ blocker, dependent: ticket, start, end, muted: false }] : [];
    }))
    : selectedDependencyEdges(tickets, visible, positions);
  const canvasHeight = rows;
  const maxLevel = full.maxLevel;
  const canvasWidth = Math.max(
    860,
    layout.padX * 2 + (maxLevel + 1) * layout.nodeWidth + maxLevel * layout.columnGap,
  );

  elements.dependencyCanvas.style.width = `${canvasWidth}px`;
  elements.dependencyCanvas.style.height = `${canvasHeight}px`;
  elements.dependencyEdges.setAttribute("viewBox", `0 0 ${canvasWidth} ${canvasHeight}`);
  elements.dependencyLines.innerHTML = selectedEdges.map(({ dependent, start, end, muted }) => {
    const edge = dependencyEdgePath(start, end, layout);
    return `<path class="dependency-edge edge-${escapeHtml(dependent.group)}${muted ? " is-muted" : ""}" data-from="${escapeHtml(dependent.number)}" d="${edge.path}" />`;
  }).join("");

  elements.dependencyNodes.replaceChildren(...tickets.map((ticket) => {
    const position = positions.get(ticket.number);
    const node = document.createElement("button");
    node.type = "button";
    node.className = "dependency-node";
    node.dataset.group = ticket.group;
    node.dataset.ticketNumber = ticket.number;
    node.style.left = `${position.x}px`;
    node.style.top = `${position.y}px`;
    if (!visible.has(ticket.number)) node.classList.add("is-muted");
    node.innerHTML = `
      <span class="dependency-node-number">${escapeHtml(ticket.number)} · ${escapeHtml(ticket.dependenciesLabel)}</span>
      <span class="dependency-node-title">${escapeHtml(ticket.title)}</span>
    `;
    return node;
  }));

  elements.dependencyHelp.textContent = state.filter === "all"
    ? `Showing ${tickets.length} tickets and ${selectedEdges.length} dependencies. Paths run from a blocker to the ticket it unlocks.`
    : visible.size
      ? selectedEdges.length
        ? `Showing ${visible.size} ${state.filter} tickets and ${selectedEdges.length} related dependency edges.`
        : `Showing ${visible.size} ${state.filter} tickets. They have no dependencies in this map.`
      : `No ${state.filter} tickets in this map. Select All to show the full graph.`;
}

function renderTickets(map) {
  const visible = map.tickets.filter((ticket) => state.filter === "all" || ticket.group === state.filter);
  elements.trail.replaceChildren(...visible.map(ticketButton));
  elements.emptyBoard.hidden = visible.length > 0;
  elements.dependencyView.hidden = state.view !== "dependencies";
  elements.trailView.hidden = state.view !== "trail";
  elements.board.dataset.view = state.view;
  for (const button of document.querySelectorAll("button[data-view]")) {
    button.setAttribute("aria-pressed", String(button.dataset.view === state.view));
  }
  if (state.view === "dependencies") renderDependencyGraph(map);
}

function renderMarkdownSections(map) {
  elements.destination.textContent = map.destination.replace(/\s+/g, " ").trim();
  document.querySelector("#map-destination").innerHTML = markdownToHtml(map.destination, map.path);
  document.querySelector("#map-notes").innerHTML = markdownToHtml(map.notes, map.path);
  document.querySelector("#decisions-so-far").innerHTML = markdownToHtml(map.decisions, map.path);
  document.querySelector("#not-yet-specified").innerHTML = markdownToHtml(map.notYetSpecified, map.path);
}

function render() {
  const map = activeMap();
  if (!map) return;
  state.activeMapId = map.id;
  elements.mapTitle.textContent = map.title;
  elements.mapPath.textContent = map.path;
  document.title = `${map.title} · Wayfinder`;
  for (const [group, element] of Object.entries(countElements)) element.textContent = map.counts[group];
  renderMapPicker(state.data.maps);
  renderMarkdownSections(map);
  renderTickets(map);
}

async function copyText(value) {
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(value);
      return true;
    } catch {
      // The fallback supports a local context that blocks the Clipboard API.
    }
  }
  const input = document.createElement("textarea");
  input.value = value;
  input.style.position = "fixed";
  input.style.opacity = "0";
  document.body.append(input);
  input.select();
  const copied = document.execCommand("copy");
  input.remove();
  return copied;
}

function openTicket(number) {
  const map = activeMap();
  const ticket = map?.tickets.find((item) => item.number === number);
  if (!ticket) return;
  state.dialogTicket = ticket;
  elements.dialogTitle.textContent = ticket.title;
  elements.dialogMeta.textContent = `Ticket ${ticket.number} · ${ticket.type}`;
  elements.dialogBody.innerHTML = markdownToHtml(ticket.markdown, ticket.path);
  elements.dialogPath.textContent = ticket.path;
  elements.dialogStatus.replaceChildren();

  const status = document.createElement("span");
  status.className = `status-token ${ticket.group}`;
  status.textContent = ticket.group;
  elements.dialogStatus.append(status);

  if (ticket.blockedBy.length) {
    const dependencies = document.createElement("span");
    dependencies.className = "status-token";
    dependencies.textContent = `Blocked by ${ticket.blockedBy.join(", ")}`;
    elements.dialogStatus.append(dependencies);
  }
  if (ticket.assignee) {
    const assignee = document.createElement("span");
    assignee.className = "status-token";
    assignee.textContent = `Assignee ${ticket.assignee}`;
    elements.dialogStatus.append(assignee);
  }
  if (!elements.dialog.open) elements.dialog.showModal();
}

document.addEventListener("click", (event) => {
  const link = event.target.closest("a[data-map-id]");
  if (!link) return;
  event.preventDefault();
  state.activeMapId = link.dataset.mapId;
  render();
  if (link.dataset.ticketNumber) openTicket(link.dataset.ticketNumber);
  else if (elements.dialog.open) elements.dialog.close();
});

async function loadMap({ quiet = false } = {}) {
  if (!quiet) updateSync("Reading the tracker");
  try {
    const headers = state.etag ? { "If-None-Match": state.etag } : {};
    const response = await fetch("/api/wayfinder", { headers });
    if (response.status === 304) {
      updateSync("Tracker is current");
      return;
    }
    if (!response.ok) throw new Error(`Tracker request failed (${response.status})`);
    state.etag = response.headers.get("ETag");
    const wasLoaded = state.data !== null;
    state.data = await response.json();
    if (!state.activeMapId || !state.data.maps.some((map) => map.id === state.activeMapId)) {
      state.activeMapId = state.data.maps.find((map) => map.id === "homehq-v1")?.id ?? state.data.maps[0]?.id ?? null;
    }
    render();
    if (elements.dialog.open && state.dialogTicket) {
      const updated = activeMap()?.tickets.find((ticket) => ticket.number === state.dialogTicket.number);
      if (updated) openTicket(updated.number);
      else elements.dialog.close();
    }
    updateSync(
      `Updated ${new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}`,
      false,
      wasLoaded,
    );
  } catch (error) {
    updateSync("Tracker unavailable", true);
    console.error(error);
  }
}

elements.switcher.addEventListener("click", (event) => {
  const button = event.target.closest("button[data-map-id]");
  if (!button) return;
  state.activeMapId = button.dataset.mapId;
  render();
});

elements.trail.addEventListener("click", (event) => {
  const button = event.target.closest("button[data-ticket-number]");
  if (button) openTicket(button.dataset.ticketNumber);
});

elements.dependencyNodes.addEventListener("click", (event) => {
  const button = event.target.closest("button[data-ticket-number]");
  if (button) openTicket(button.dataset.ticketNumber);
});

document.querySelector(".view-switcher").addEventListener("click", (event) => {
  const button = event.target.closest("button[data-view]");
  if (!button) return;
  state.view = button.dataset.view;
  renderTickets(activeMap());
});

document.querySelector(".filters").addEventListener("click", (event) => {
  const button = event.target.closest("button[data-filter]");
  if (!button) return;
  state.filter = button.dataset.filter;
  for (const filterButton of document.querySelectorAll("button[data-filter]")) {
    filterButton.setAttribute("aria-pressed", String(filterButton === button));
  }
  renderTickets(activeMap());
});

let dependencyResizeFrame = 0;
window.addEventListener("resize", () => {
  cancelAnimationFrame(dependencyResizeFrame);
  dependencyResizeFrame = requestAnimationFrame(() => {
    if (state.view === "dependencies") renderDependencyGraph(activeMap());
  });
});

elements.closeDialog.addEventListener("click", () => elements.dialog.close());
elements.dialog.addEventListener("click", (event) => {
  if (event.target === elements.dialog) elements.dialog.close();
});
elements.copyPath.addEventListener("click", async () => {
  if (!state.dialogTicket) return;
  const copied = await copyText(state.dialogTicket.path);
  elements.copyPath.textContent = copied ? "Copied" : "Copy failed";
  window.setTimeout(() => { elements.copyPath.textContent = "Copy path"; }, 1400);
});
loadMap();
window.setInterval(() => loadMap({ quiet: true }), 2500);
