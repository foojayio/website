// Opens Ketch's preferences modal from any link carrying data-ketch-preferences,
// or pointing at the policy's #cookies anchor. Bound to the LINK (keyboard-safe);
// with Ketch absent the link just navigates.
(function () {
  function bind(a) {
    a.addEventListener('click', function (e) {
      if (typeof window.ketch !== 'function') return;
      e.preventDefault();
      window.ketch('showPreferences', { tab: 'consentsTab', showConsentsTab: true, showRightsTab: true });
    });
  }
  document.querySelectorAll('a[data-ketch-preferences], .prose a[href$="#cookies"]').forEach(bind);
})();
