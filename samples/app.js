// Browser-only script: updates the status banner when opened in a browser.
// PD4ML does not execute client-side JavaScript during PDF conversion.
(function () {
  var el = document.getElementById("js-status");
  if (el) {
    el.className = "js-active";
    el.textContent = "JavaScript executed in browser at " + new Date().toISOString();
  }
})();
