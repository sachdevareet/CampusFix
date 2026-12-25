const API = "/api";

function getSession() {
  try { return JSON.parse(sessionStorage.getItem("cf_user") || "{}"); }
  catch { return {}; }
}

function setSession(user) {
  sessionStorage.setItem("cf_user", JSON.stringify(user));
}

function esc(s) {
  return String(s ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function showToast(msg) {
  let t = document.getElementById("cfToast");
  if (!t) {
    t = document.createElement("div");
    t.id = "cfToast";
    t.style.cssText = "position:fixed;right:20px;bottom:20px;z-index:999;padding:12px 18px;border-radius:14px;background:#231836;color:#fff;font-weight:700;box-shadow:0 12px 28px rgba(35,24,54,.25);";
    document.body.appendChild(t);
  }
  t.textContent = msg;
  t.style.display = "block";
  clearTimeout(window.__cfTimer);
  window.__cfTimer = setTimeout(() => { t.style.display = "none"; }, 3000);
}