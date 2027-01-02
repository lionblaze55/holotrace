// Keeps the download buttons current between site builds: asks GitHub for the latest release
// and updates the links if a newer one is out. If the request fails, the built links stay.
(function () {
  // what each platform's download ends with, as in build.py
  var ends = { Android: ".apk", Linux: "-linux-x64.tar.gz" };
  var buttons = document.querySelectorAll("[data-download]");
  if (!buttons.length) return;
  fetch("https://api.github.com/repos/lionblaze55/holotrace/releases/latest", { headers: { Accept: "application/vnd.github+json" } })
    .then(function (r) { return r.ok ? r.json() : null; })
    .then(function (rel) {
      if (!rel) return;
      buttons.forEach(function (b) {
        var file = (rel.assets || []).filter(function (a) { return a.name.endsWith(ends[b.dataset.download]); })[0];
        if (!file) return;
        b.href = file.browser_download_url;
        b.querySelector("[data-size]").textContent = (file.size / 1048576).toFixed(1) + " MB";
      });
      var date = new Date(rel.published_at).toLocaleDateString("en-US", { month: "long", day: "numeric", year: "numeric" });
      document.querySelectorAll("[data-latest-meta]").forEach(function (m) { m.textContent = "Version " + rel.tag_name.replace(/^v/, "") + " · " + date; });
    })
    .catch(function () {});
})();

// On a phone the wiki's page list is one row you swipe along: start it at the page you're on.
(function () {
  var cur = document.querySelector(".wiki-nav a[aria-current]");
  if (cur && cur.parentElement.scrollWidth > cur.parentElement.clientWidth) {
    cur.parentElement.scrollLeft = cur.offsetLeft - cur.parentElement.clientWidth / 2 + cur.clientWidth / 2;
  }
})();
