"use strict";
function fallback() {
  const status = document.getElementById("status");
  if (status) status.innerHTML = 'Could not load the app. Check your connection and use a browser with WebAssembly GC.<br><a href="https://github.com/KaBoom420/kmp-market-replay">Download the desktop app</a>';
}
window.addEventListener("error", fallback, true);
window.addEventListener("unhandledrejection", fallback);
