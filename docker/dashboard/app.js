// Rescue-center dashboard. Plain JS, no build step. All text is inserted with textContent,
// never innerHTML, so nothing from the API can run as markup.
"use strict";

const TOKEN_KEY = "afterlight.dashboardToken";
const REFRESH_MS = 5000;
const $ = (id) => document.getElementById(id);
let timer = null;
// From the summary: false while the server only logs alerts (no SMS provider configured).
let notificationsReachPeople = false;

function token() { return sessionStorage.getItem(TOKEN_KEY); }

async function api(path) {
  const response = await fetch(path, { headers: { Authorization: "Bearer " + token() } });
  if (response.status === 401) throw new Error("unauthorized");
  if (response.status === 503) throw new Error("The dashboard is disabled: set DASHBOARD_TOKEN for the backend.");
  if (!response.ok) throw new Error("Server answered " + response.status);
  return response.json();
}

function ago(iso) {
  const seconds = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 1000));
  if (seconds < 60) return seconds + " s ago";
  if (seconds < 3600) return Math.round(seconds / 60) + " min ago";
  return Math.round(seconds / 3600) + " h ago";
}

function cell(text, className) {
  const td = document.createElement("td");
  td.textContent = text;
  if (className) td.className = className;
  return td;
}

function contactsText(row) {
  if (!row.registeredSender) return "Not registered";
  switch (row.notification) {
    case "SENT": return notificationsReachPeople ? "Notified" : "Prepared, log only";
    case "FAILED": return "Failed";
    case "RATE_LIMITED": return "Daily limit reached";
    default: return "Pending";
  }
}

async function refresh() {
  try {
    const [summary, rows] = await Promise.all([api("/api/v1/dashboard/summary"), api("/api/v1/dashboard/sos?limit=100")]);
    notificationsReachPeople = summary.notificationsReachPeople === true;
    $("sent-label").textContent = notificationsReachPeople ? "Contacts notified" : "Prepared, log only (no SMS provider)";
    $("provider-note").hidden = notificationsReachPeople;
    $("active").textContent = summary.activeSos;
    $("acked").textContent = summary.acknowledgedSos;
    $("sent").textContent = summary.notificationsSent;
    $("failed").textContent = summary.notificationsFailed;
    $("pending").textContent = summary.outboxPending;
    $("users").textContent = summary.registeredUsers;

    const body = $("rows");
    body.replaceChildren(...rows.map((row) => {
      const tr = document.createElement("tr");
      // The server does not check who signed an ACK, so no row is shown as resolved:
      // every row keeps the "open" mark and an ACK gets no "ok" colour.
      tr.className = "open";
      tr.append(
        cell(ago(row.receivedAt)),
        cell(new Date(row.createdAt).toLocaleString()),
        cell(String(row.hops)),
        cell(String(row.sightings)),
        cell(row.acknowledged ? "ACK received, signer not verified" : "Not yet", row.acknowledged ? "" : "todo"),
        cell(contactsText(row), row.notification === "FAILED" ? "todo" : ""),
        cell(row.id.slice(0, 8), "mono"),
      );
      return tr;
    }));
    $("empty").hidden = rows.length > 0;
    $("updated").textContent = "updated " + new Date().toLocaleTimeString();
    $("error").textContent = "";
  } catch (error) {
    if (error.message === "unauthorized") { showLogin("Wrong token."); return; }
    $("error").textContent = error.message;
  }
}

function showLogin(message) {
  clearInterval(timer);
  sessionStorage.removeItem(TOKEN_KEY);
  $("app").hidden = true;
  $("login").hidden = false;
  $("login-error").textContent = message || "";
  $("token").focus();
}

function showApp() {
  $("login").hidden = true;
  $("app").hidden = false;
  refresh();
  clearInterval(timer);
  timer = setInterval(refresh, REFRESH_MS);
}

$("login-form").addEventListener("submit", (event) => {
  event.preventDefault();
  sessionStorage.setItem(TOKEN_KEY, $("token").value.trim());
  $("token").value = "";
  showApp();
});
$("logout").addEventListener("click", () => showLogin());

if (token()) showApp(); else showLogin();
