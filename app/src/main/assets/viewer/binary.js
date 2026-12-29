"use strict";

var PAGE_BYTES = 4096;
var totalBytes = -1;
var currentOffset = 0;

var elName = document.getElementById("fileName");
var elDetected = document.getElementById("detectedType");
var elSize = document.getElementById("fileSize");
var elMime = document.getElementById("fileMime");
var elMagic = document.getElementById("magicHex");
var elHash = document.getElementById("fileHash");
var elHex = document.getElementById("hexDump");
var elInfo = document.getElementById("pageInfo");
var btnPrev = document.getElementById("btnPrev");
var btnNext = document.getElementById("btnNext");

elName.textContent = vwName;

vwOnCommand(function (msg) {
  vwBarSaid(msg);
});

document.getElementById("btnAsText").addEventListener("click", function () {
  location.replace(
    "text.html?name=" + encodeURIComponent(vwName) + "&ext=" + encodeURIComponent(vwExt)
  );
});

document.getElementById("btnOpenElsewhere").addEventListener("click", function () {
  vwTellApp("elsewhere");
});

function formatBytes(n) {
  if (n < 0 || !isFinite(n)) return "Unknown";
  if (n === 0) return "0 B";
  var units = ["B", "KB", "MB", "GB", "TB"];
  var i = 0;
  var v = n;
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024;
    i++;
  }
  return (i === 0 ? v : v.toFixed(v >= 10 ? 1 : 2)) + " " + units[i] + " (" + n.toLocaleString() + " B)";
}

function toHex(num, width) {
  var s = Math.max(0, num).toString(16).toUpperCase();
  while (s.length < width) s = "0" + s;
  return s;
}

function renderHex(bytes, baseOffset) {
  if (!bytes || !bytes.length) {
    return "(empty file / end of stream)";
  }
  var lines = [];
  for (var i = 0; i < bytes.length; i += 16) {
    var addr = toHex(baseOffset + i, 8);
    var hexParts = [];
    var ascii = "";
    for (var j = 0; j < 16; j++) {
      if (i + j < bytes.length) {
        var b = bytes[i + j];
        hexParts.push(toHex(b, 2));
        ascii += (b >= 32 && b <= 126) ? String.fromCharCode(b) : ".";
      } else {
        hexParts.push("  ");
        ascii += " ";
      }
      if (j === 7) hexParts.push("");
    }
    lines.push(addr + "  " + hexParts.join(" ") + "  |" + ascii + "|");
  }
  return lines.join("\n");
}

function updatePager(loadedLen) {
  var end = currentOffset + Math.max(0, loadedLen - 1);
  if (loadedLen <= 0) {
    elInfo.textContent = "0x" + toHex(currentOffset, 8) + " (empty)";
  } else {
    elInfo.textContent = "0x" + toHex(currentOffset, 8) + " – 0x" + toHex(end, 8);
  }
  btnPrev.disabled = currentOffset <= 0;
  btnNext.disabled = totalBytes >= 0 ? (currentOffset + PAGE_BYTES >= totalBytes) : (loadedLen < PAGE_BYTES);
}

function loadSlice(offset) {
  if (offset < 0) offset = 0;
  if (totalBytes > 0 && offset >= totalBytes) {
    offset = Math.max(0, Math.floor((totalBytes - 1) / PAGE_BYTES) * PAGE_BYTES);
  }
  currentOffset = offset;
  var end = offset + PAGE_BYTES - 1;
  elHex.textContent = "Loading offset 0x" + toHex(offset, 8) + "…";
  fetch(vwDocUrl(), { headers: { "Range": "bytes=" + offset + "-" + end } })
    .then(function (r) {
      if (!r.ok) throw new Error("HTTP " + r.status);
      return r.arrayBuffer();
    })
    .then(function (buf) {
      var view = new Uint8Array(buf);
      var slice = view.length > PAGE_BYTES ? view.subarray(offset, offset + PAGE_BYTES) : view;
      elHex.textContent = renderHex(slice, offset);
      updatePager(slice.length);
    })
    .catch(function (err) {
      elHex.textContent = "Could not read bytes: " + err.message;
      btnPrev.disabled = currentOffset <= 0;
      btnNext.disabled = true;
    });
}

btnPrev.addEventListener("click", function () {
  loadSlice(Math.max(0, currentOffset - PAGE_BYTES));
});

btnNext.addEventListener("click", function () {
  loadSlice(currentOffset + PAGE_BYTES);
});

document.getElementById("offsetForm").addEventListener("submit", function (e) {
  e.preventDefault();
  var raw = document.getElementById("offsetInput").value.trim().replace(/^0x/i, "");
  if (!/^[0-9a-f]+$/i.test(raw)) return;
  var parsed = parseInt(raw, 16);
  if (isFinite(parsed) && parsed >= 0) loadSlice(parsed);
});

fetch("/inspect")
  .then(function (r) {
    if (!r.ok) throw new Error("HTTP " + r.status);
    return r.json();
  })
  .then(function (meta) {
    elName.textContent = meta.name || vwName;
    elDetected.textContent = meta.detected || "Binary data";
    totalBytes = typeof meta.size === "number" ? meta.size : -1;
    elSize.textContent = formatBytes(totalBytes);
    elMime.textContent = meta.mime || "application/octet-stream";
    elMagic.textContent = meta.magicHex || "—";
    elHash.textContent = meta.sha256
      ? meta.sha256 + (meta.sha256Truncated ? " (first 32 MB)" : "")
      : "—";
    loadSlice(0);
  })
  .catch(function () {
    elDetected.textContent = "Binary file (Universal Inspector)";
    loadSlice(0);
  });
