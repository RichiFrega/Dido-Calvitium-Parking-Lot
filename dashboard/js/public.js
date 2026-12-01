const freeEl = document.getElementById("free");
const labelEl = document.getElementById("label");

async function refreshPublic() {
    try {
        const res = await fetch("/api/public");
        if (!res.ok) throw new Error("Errore HTTP " + res.status);
        const p = await res.json();

        if (p.alarm) {
            freeEl.textContent = "!";
            labelEl.textContent = "EVACUARE";
            document.body.className = "state-alarm";
        }
        else if (p.parking === "CLOSED") {
            freeEl.textContent = "-";
            labelEl.textContent = "PARCHEGGIO CHIUSO";
            document.body.className = "state-closed";
        }
        else if (p.parking === "FULL") {
            freeEl.textContent = "0";
            labelEl.textContent = "PARCHEGGIO PIENO";
            document.body.className = "state-full";
        }
        else {
            freeEl.textContent = `${p.free} / ${p.capacity}`;
            labelEl.textContent = "POSTI LIBERI";
            document.body.className = "state-ok";
        }
    } catch (e) {
        freeEl.textContent = "-";
        labelEl.textContent = "NON DISPONIBILE";
        document.body.className = "state-offline";
    }
}

refreshPublic();
setInterval(refreshPublic, 2000);