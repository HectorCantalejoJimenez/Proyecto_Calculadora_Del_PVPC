"use strict";

const form = document.querySelector("#invoice-form");
const fileInput = document.querySelector("#consumption-file");
const dropzone = document.querySelector("#dropzone");
const selectedFilePanel = document.querySelector("#selected-file");
const fileNameElement = document.querySelector("#file-name");
const fileSizeElement = document.querySelector("#file-size");
const calculateButton = document.querySelector("#calculate-button");
const statusMessage = document.querySelector("#form-status");
const resultSection = document.querySelector("#result-section");
const MAX_FILE_BYTES = 20 * 1024 * 1024;
let selectedFile = null;

function isSupportedFile(file) {
  return /\.(csv|xlsx|xlsm)$/i.test(file.name);
}

function setSelectedFile(file) {
  statusMessage.textContent = "";
  statusMessage.classList.remove("is-success");
  resultSection.hidden = true;
  if (!file) {
    selectedFile = null;
    selectedFilePanel.hidden = true;
    fileInput.value = "";
    return;
  }
  if (!isSupportedFile(file)) {
    selectedFile = null;
    selectedFilePanel.hidden = true;
    fileInput.value = "";
    showError("Elige un archivo CSV, XLSX o XLSM.");
    return;
  }
  if (file.size > MAX_FILE_BYTES) {
    selectedFile = null;
    selectedFilePanel.hidden = true;
    fileInput.value = "";
    showError("El archivo supera el límite de 20 MB.");
    return;
  }
  selectedFile = file;
  fileNameElement.textContent = file.name;
  fileSizeElement.textContent = formatFileSize(file.size);
  selectedFilePanel.hidden = false;
}

function formatFileSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function showError(message) {
  statusMessage.textContent = message;
  statusMessage.classList.remove("is-success");
}

function setText(id, value) {
  document.getElementById(id).textContent = value;
}

function money(value) {
  return new Intl.NumberFormat("es-ES", {
    style: "currency",
    currency: "EUR",
    minimumFractionDigits: 2,
    maximumFractionDigits: 2
  }).format(value);
}

function hourlyMoney(value) {
  return new Intl.NumberFormat("es-ES", {
    style: "currency",
    currency: "EUR",
    minimumFractionDigits: 4,
    maximumFractionDigits: 4
  }).format(value);
}

function quantity(value, maximumFractionDigits = 2) {
  return new Intl.NumberFormat("es-ES", {
    minimumFractionDigits: 0,
    maximumFractionDigits
  }).format(value);
}

function csvNumber(value) {
  return new Intl.NumberFormat("es-ES", {
    useGrouping: false,
    maximumFractionDigits: 12
  }).format(value);
}

function displayDate(value) {
  const withoutZoneId = value.replace(/\[[^\]]+\]$/, "");
  const date = new Date(withoutZoneId);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("es-ES", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23",
    timeZone: "Europe/Madrid",
    timeZoneName: "shortOffset"
  }).format(date);
}

function displayPeriodDate(value) {
  const [year, month, day] = value.split("-").map(Number);
  const date = new Date(Date.UTC(year, month - 1, day, 12));
  return new Intl.DateTimeFormat("es-ES", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "Europe/Madrid"
  }).format(date);
}

function renderInvoice(invoice) {
  const fullName = `${invoice.nombre} ${invoice.apellidos}`.trim();
  const initials = fullName.split(/\s+/).slice(0, 2).map(part => part[0]).join("");
  const records = invoice.registros;
  const averagePrice = invoice.consumoTotalKwh === 0
    ? 0
    : invoice.energia / invoice.consumoTotalKwh;
  setText("result-total", money(invoice.total));
  setText("owner-initials", initials.toLocaleUpperCase("es-ES"));
  setText("owner-name", fullName);
  setText("invoice-date", `Emitida el ${displayDate(invoice.fechaEmision)}`);
  setText("result-period",
    `${displayPeriodDate(invoice.periodoDesde)} — ${displayPeriodDate(invoice.periodoHasta)}`);
  setText("result-days-records",
    `${quantity(invoice.diasFacturados, 0)} días · ${quantity(records.length, 0)} lecturas`);
  setText("result-consumption", `${quantity(invoice.consumoTotalKwh, 3)} kWh`);
  setText("result-average-price", `${quantity(averagePrice, 6)} €/kWh`);
  setText("result-zone", `${invoice.zona} · ${invoice.impuestoNombre}`);
  setText("result-file", invoice.archivo);
  setText("line-energy-calc",
    `Suma de ${quantity(records.length, 0)} consumos × precio horario`);
  setText("line-energy", money(invoice.energia));
  setText("line-p1-calc",
    `${quantity(invoice.potenciaP1Kw, 2)} kW × ${quantity(invoice.potenciaP1PrecioDia, 5)} €/kW/día × ${invoice.diasFacturados} días`);
  setText("line-p1", money(invoice.potenciaP1));
  setText("line-p2-calc",
    `${quantity(invoice.potenciaP2Kw, 2)} kW × ${quantity(invoice.potenciaP2PrecioDia, 5)} €/kW/día × ${invoice.diasFacturados} días`);
  setText("line-p2", money(invoice.potenciaP2));
  setText("line-bonus-calc",
    `${quantity(invoice.bonoSocialPrecioDia, 5)} €/día × ${invoice.diasFacturados} días`);
  setText("line-bonus", money(invoice.bonoSocial));
  setText("line-iee-calc",
    `${quantity(invoice.ieePorcentaje, 6)} % sobre energía + potencia${invoice.ieeMinimoActivado ? ` · mínimo ${quantity(invoice.ieeMinimoEurosMwh, 2)} €/MWh` : ""}`);
  setText("line-iee", money(invoice.iee));
  setText("line-meter-calc",
    `${quantity(invoice.contadorAlquilerPrecioDia, 5)} €/día × ${invoice.diasFacturados} días`);
  setText("line-meter", money(invoice.alquilerContador));
  setText("line-base", money(invoice.baseImponible));
  setText("line-tax-name", invoice.impuestoNombre);
  setText("line-tax-rate", `(${quantity(invoice.impuestoPorcentaje, 3)} %)`);
  setText("line-tax", money(invoice.impuestoImporte));
  setText("line-total", money(invoice.total));
  setText("records-count", `${quantity(records.length, 0)} registros`);
  setText("hourly-total-consumption", `${quantity(invoice.consumoTotalKwh, 3)} kWh`);
  setText("hourly-average-price", `${quantity(averagePrice, 6)} €/kWh`);
  setText("hourly-energy-total", money(invoice.energia));
  renderHourlyRecords(records);
  resultSection.hidden = false;
  resultSection.scrollIntoView({ behavior: "smooth", block: "start" });
}

function renderHourlyRecords(records) {
  const body = document.querySelector("#hourly-records");
  const rows = document.createDocumentFragment();
  for (const record of records) {
    const row = document.createElement("tr");
    const values = [
      displayDate(record.fechaHora),
      `${quantity(record.consumoKwh, 4)} kWh`,
      `${quantity(record.precioKwh, 6)} €/kWh`,
      hourlyMoney(record.importe)
    ];
    for (const value of values) {
      const cell = document.createElement("td");
      cell.textContent = value;
      row.append(cell);
    }
    rows.append(row);
  }
  body.replaceChildren(rows);
}

function downloadHourlyRecords() {
  if (!window.lastInvoice) return;
  const rows = [
    ["fecha_hora", "consumo_kwh", "precio_eur_kwh", "importe_eur"],
    ...window.lastInvoice.registros.map(record => [
      record.fechaHora,
      csvNumber(record.consumoKwh),
      csvNumber(record.precioKwh),
      csvNumber(record.importe)
    ])
  ];
  const csv = rows.map(row => row.map(value => {
    const text = String(value).replaceAll('"', '""');
    return `"${text}"`;
  }).join(";")).join("\r\n");
  const blob = new Blob([`\uFEFF${csv}`], { type: "text/csv;charset=utf-8" });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(blob);
  link.download = "detalle-consumo-horario.csv";
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 0);
}

fileInput.addEventListener("change", () => {
  setSelectedFile(fileInput.files[0] || null);
});

document.querySelector("#remove-file").addEventListener("click", () => {
  setSelectedFile(null);
});

dropzone.addEventListener("keydown", event => {
  if (event.key === "Enter" || event.key === " ") {
    event.preventDefault();
    fileInput.click();
  }
});

for (const eventName of ["dragenter", "dragover"]) {
  dropzone.addEventListener(eventName, event => {
    event.preventDefault();
    dropzone.classList.add("is-dragging");
  });
}

for (const eventName of ["dragleave", "drop"]) {
  dropzone.addEventListener(eventName, event => {
    event.preventDefault();
    dropzone.classList.remove("is-dragging");
  });
}

dropzone.addEventListener("drop", event => {
  const file = event.dataTransfer.files[0];
  if (!file) return;
  setSelectedFile(file);
  if (selectedFile) {
    const transfer = new DataTransfer();
    transfer.items.add(file);
    fileInput.files = transfer.files;
  }
});

form.addEventListener("submit", async event => {
  event.preventDefault();
  resultSection.hidden = true;
  statusMessage.textContent = "";
  statusMessage.classList.remove("is-success");
  if (!selectedFile) {
    showError("Añade primero tu archivo de consumo.");
    return;
  }
  if (!form.reportValidity()) return;

  calculateButton.disabled = true;
  calculateButton.classList.add("is-loading");
  calculateButton.querySelector("span:first-child").textContent = "Calculando";
  try {
    const formData = new FormData();
    formData.append("nombre", form.elements.nombre.value.trim());
    formData.append("apellidos", form.elements.apellidos.value.trim());
    formData.append("zona", form.elements.zona.value);
    formData.append("nombreArchivo", selectedFile.name);
    formData.append("archivo", selectedFile, selectedFile.name);

    const response = await fetch("/api/facturas", {
      method: "POST",
      body: formData
    });
    const result = await response.json();
    if (!response.ok) {
      throw new Error(result.error || "No se pudo calcular la factura.");
    }
    window.lastInvoice = result;
    renderInvoice(result);
    statusMessage.textContent = "Factura calculada y guardada en el registro.";
    statusMessage.classList.add("is-success");
  } catch (error) {
    showError(error instanceof TypeError
      ? "No se pudo conectar con el servidor. Comprueba que siga abierto."
      : error.message);
  } finally {
    calculateButton.disabled = false;
    calculateButton.classList.remove("is-loading");
    calculateButton.querySelector("span:first-child").textContent = "Calcular factura";
  }
});

document.querySelector("#download-detail").addEventListener("click", downloadHourlyRecords);
document.querySelector("#print-invoice").addEventListener("click", () => {
  document.querySelector("#hourly-details").open = true;
  window.print();
});
