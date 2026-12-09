const LABELS = {
  AVAILABLE: ["Aperto", "ok"],
  FULL: ["Pieno", "bad"],
  CLOSED: ["Chiuso", "off"],
  NORMAL: ["Normale", "ok"],
  WARNING: ["Attenzione", "warn"],
  CRITICAL: ["Critico", "bad"],
  ALARM: ["ALLARME", "bad"],
  CONNECTED: ["Collegato", "ok"],
  SLEEPING: ["In sleep", "warn"],
  DISCONNECTED: ["Non collegato", "bad"],
  ONLINE: ["Online", "ok"],
  OFFLINE: ["Offline", "bad"],
  OPEN: "Aperta",
  CLOSED_BARRIER: "Chiusa",
  UNKNOWN: "Sconosciuta"
};

const EVENT_NAMES = {
  ENTER: "Ingresso",
  EXIT: "Uscita",
  ABORT: "Transito annullato",
  MANUAL_OPEN: "Apertura manuale",
  REMOTE_OPEN: "Apertura da dashboard",
  ALARM_ON: "Allarme attivato",
  ALARM_OFF: "Allarme rientrato",
  ALARM_RESET: "Reset allarme",
  PARKING_CLOSED: "Parcheggio chiuso",
  PARKING_OPENED: "Parcheggio aperto"
};

let toastTimer;

function toast(msg){
    const el = document.getElementById("toast");
    el.textContent = msg;
    el.style.display = "block";
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
        el.style.display = "none";
    }, 3500);
}

function setBadge(el, key) {
    const [text, cls] = LABELS[key] || [key, "off"];
    el.textContent = text;
    el.className = "badge " + cls;
}

const fmt = (val, unit) => (val == null ? "–" : `${val.toFixed(1)} ${unit}`);
const hhmm = (ms) => new Date(ms).toLocaleTimeString("it-IT");

async function api(method, path, body) {
  const res = await fetch(path, {
    method,
    headers: body ? { "Content-Type": "application/json" } : {},
    body: body ? JSON.stringify(body) : undefined
  });
  let data = null;
  try {
    data = await res.json();
  } catch (_) {}

  if (!res.ok) {
    throw new Error((data && data.error) || `Errore ${res.status}`);
  }
  return data;
}

async function sendCommand(method, path, body, okMessage) {
  try {
    await api(method, path, body);
    if (okMessage) toast(okMessage);
    refreshStatus();
  } catch (err) {
    toast(err.message);
  }
}

function renderBanners(list) {
    const container = document.getElementById("banners");
    container.innerHTML = "";
    for (const [cls, text] of list) {
        const div = document.createElement("div");
        div.className = "banner " + cls;
        div.textContent = text;
        container.appendChild(div);
    }
}

async function refreshStatus(){
    let s;
    try {
        s = await api("GET", "/api/status");
    } catch (_) {
        renderBanners([["bad", "Control Unit non raggiungibile"]]);
        return;
    }

    const alerts = [];

    // Parking
    document.getElementById("free").textContent = s.free;
    document.getElementById("occ").textContent = s.occupied;
    document.getElementById("cap").textContent = s.capacity;
    setBadge(document.getElementById("park"), s.parking);

    const isClosed = s.parking === "CLOSED";
    document.getElementById("btnPark").textContent = isClosed ? "Apri Parcheggio" : "Chiudi Parcheggio";
    document.getElementById("btnPark").className = isClosed ? "pri" : "danger";

    if (document.activeElement !== document.getElementById("capIn")) {
        document.getElementById("capIn").value = s.capacity;
    }

    // Air Quality
    const air = s.air;
    setBadge(document.getElementById("level"), air.level)
    document.getElementById("temp").textContent = fmt(air.temp, "°C");
    document.getElementById("co").textContent = fmt(air.co, "ppm");
    document.getElementById("upd").textContent = air.updated ? hhmm(air.updated) : "Nessun Dato";
    document.getElementById("per").textContent = `${air.period_ms} ms`;
    setBadge(document.getElementById("esp"), s.esp.link);
    document.getElementById("btnReset").disabled = air.level != "ALARM";

    // Ventilation
    document.getElementById("vent").textContent = s.ventilation.level;
    document.getElementById("vmode").textContent = s.ventilation.mode === "AUTO" ? "Automatica" : "Manuale";
    if (document.activeElement !== document.getElementById("vSlider")) {
        document.getElementById("vSlider").value = s.ventilation.level;
        document.getElementById("vOut").textContent = s.ventilation.level;
    }
    document.getElementById("vNote").textContent = air.level === "ALARM"
        ? "Allarme la ventilazione resta al 100%"
        : "";
    

    // Gate
    setBadge(document.getElementById("glink"), s.gate.link);
    document.getElementById("gbar").textContent =
        s.gate.barrier === "CLOSED" ? "Chiusa" : (LABELS[s.gate.barrier] || s.gate.barrier);
    document.getElementById("btnGate").disabled = s.gate.link === "DISCONNECTED";

    // Banner
    if (air.level === "ALARM") {
        alerts.push(["bad", "ALLARME CO: Evacuare"]);
    }

    if (s.gate.link === "DISCONNECTED") {
    alerts.push(["bad", "Gate Non Collegato"]);
    }
    else if (s.gate.link === "SLEEPING") {
        alerts.push(["off", "Gate in Sleep"]);
    }

    if (s.esp.link === "OFFLINE") {
        alerts.push(["warn", "ESP32 Non Collegato"]);
    }
    else if (air.updated && Date.now() - air.updated > 3 * air.period_ms) {
        alerts.push(["warn", "Dati dell’aria Non Aggiornati"]);
    }

    if (isClosed) {
        alerts.push(["off", "Parcheggio Chiuso: Ingressi Negati, Uscite Consentite"]);
    }

    renderBanners(alerts);
}

// CHART

function drawChart(id, points, color){
    const svg = document.getElementById(id);
    if (points.length < 2) {
        svg.innerHTML = '<text x="10" y="20" class="lbl">dati insufficienti</text>';
        return;
    }

    const times = points.map((p) => p[0]);
    const values = points.map((p) => p[1]);
    const tMin = Math.min(...times);
    const tMax = Math.max(...times) || 1;
    let vMin = Math.min(...values);
    let vMax = Math.max(...values);

    if (vMax - vMin < 1) {
        vMin -= 0.5;
        vMax += 0.5;
    }
    const pad = (vMax - vMin) * 0.1;
    vMin -= pad;
    vMax += pad;

    const mapX = (t) => 40 + ((t - tMin) / (tMax - tMin || 1)) * 550;
    const mapY = (v) => 135 - ((v - vMin) / (vMax - vMin)) * 120;
    const coords = points.map((p) => `${mapX(p[0]).toFixed(1)},${mapY(p[1]).toFixed(1)}`).join(" ");

    svg.innerHTML = `
        <line class="axis" x1="40" y1="135" x2="590" y2="135"/>
        <line class="axis" x1="40" y1="15" x2="40" y2="135"/>
        <text class="lbl" x="36" y="22" text-anchor="end">${vMax.toFixed(0)}</text>
        <text class="lbl" x="36" y="135" text-anchor="end">${vMin.toFixed(0)}</text>
        <text class="lbl" x="40" y="148">${hhmm(tMin)}</text>
        <text class="lbl" x="590" y="148" text-anchor="end">${hhmm(tMax)}</text>
        <polyline points="${coords}" fill="none" stroke="${color}" stroke-width="2" vector-effect="non-scaling-stroke"/>
    `;
}

async function refreshHistory() {
    try {
        const h = await api("GET", "/api/history?n=100");

        drawChart("chT", h.air.filter((x) => x.temp != null).map((x) => [x.ts, x.temp]), "var(--t)");
        drawChart("chC", h.air.filter((x) => x.co != null).map((x) => [x.ts, x.co]), "var(--c)");

        const st = h.stats;
        const fmtStats = (o) => (o.min == null ? "–" : `min ${o.min} · max ${o.max} · media ${o.avg}`);
        document.getElementById("stats").textContent =
        `Da mezzanotte (${new Date(st.since).toLocaleDateString("it-IT")}) — ` +
        `Temperatura: ${fmtStats(st.temp)} °C. CO: ${fmtStats(st.co)} ppm.`;

        const ul = document.getElementById("events");
        ul.innerHTML = "";
        const recent = h.events.slice(-30).reverse();

        if (!recent.length) {
        ul.innerHTML = "<li><span>nessun evento</span></li>";
        return;
        }

        for (const ev of recent) {
        const li = document.createElement("li");
        const timeSpan = document.createElement("span");
        const typeSpan = document.createElement("span");
        timeSpan.textContent = hhmm(ev.ts);
        typeSpan.textContent = EVENT_NAMES[ev.type] || ev.type;
        li.append(timeSpan, typeSpan);
        ul.appendChild(li);
        }
    } catch (e) {}
}

// Button

document.getElementById("vSlider").addEventListener("input", (e) => {
  document.getElementById("vOut").textContent = e.target.value;
});

document.getElementById("btnManual").addEventListener("click", () => {
  const level = Number(document.getElementById("vSlider").value);
  sendCommand("POST", "/api/ventilation", { mode: "MANUAL", level }, "Ventilazione manuale impostata");
});

document.getElementById("btnAuto").addEventListener("click", () => {
  sendCommand("POST", "/api/ventilation", { mode: "AUTO" }, "Ventilazione in automatico");
});

document.getElementById("btnReset").addEventListener("click", () => {
  sendCommand("POST", "/api/alarm/reset", null, "Allarme resettato");
});

document.getElementById("btnGate").addEventListener("click", () => {
  sendCommand("POST", "/api/gate/open", null, "Comando di apertura inviato");
});

document.getElementById("btnPark").addEventListener("click", () => {
  const isClosed = document.getElementById("park").textContent === "Chiuso";
  if (!isClosed && !confirm("Chiudere il parcheggio? Gli ingressi verranno negati.")) {
    return;
  }
  sendCommand(
    "POST",
    isClosed ? "/api/parking/open" : "/api/parking/close",
    null,
    isClosed ? "Parcheggio aperto" : "Parcheggio chiuso"
  );
});

document.getElementById("btnCap").addEventListener("click", () => {
  const capacity = parseInt(document.getElementById("capIn").value, 10);
  if (!(capacity >= 1 && capacity <= 99)) {
    toast("La capienza deve essere tra 1 e 99");
    return;
  }
  sendCommand("PUT", "/api/config/capacity", { capacity }, "Capienza aggiornata");
});


refreshStatus();
refreshHistory();
setInterval(refreshStatus, 2000);
setInterval(refreshHistory, 10000);