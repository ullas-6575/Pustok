// Shared page behaviour, loaded by the site header on every page that has it. No inline scripts are allowed by the
// Content-Security-Policy, so pages opt in with attributes:
//   data-confirm="Question?"  on a form or a button: ask before it is submitted.
//   data-no-pending           on a form: leave its submit buttons alone.
(function () {
  var PENDING = 'Working...';
  var touched = [];

  function lock(form, submitter) {
    var controls = form.querySelectorAll('button[type="submit"], button:not([type]), input[type="submit"]');
    for (var i = 0; i < controls.length; i++) {
      var el = controls[i];
      touched.push({ el: el, html: el.innerHTML, value: el.value });
      el.disabled = true;
      if (el === submitter) {
        if (el.tagName === 'BUTTON') { el.textContent = PENDING; } else { el.value = PENDING; }
      }
    }
  }

  // A button that asks first: cancelling the click stops the submission.
  document.addEventListener('click', function (event) {
    var button = event.target.closest ? event.target.closest('button[data-confirm]') : null;
    if (button && !window.confirm(button.getAttribute('data-confirm'))) { event.preventDefault(); }
  });

  // A form that asks first.
  document.addEventListener('submit', function (event) {
    var form = event.target;
    var question = form && form.tagName === 'FORM' ? form.getAttribute('data-confirm') : null;
    if (question && !window.confirm(question)) { event.preventDefault(); }
  });

  // Double-submit guard: after a form submits, its submit buttons are disabled and show a pending label.
  // Skipped for forms with data-no-pending, a non-_self target, or a script that cancels the submit.
  document.addEventListener('submit', function (event) {
    var form = event.target;
    if (!form || form.tagName !== 'FORM' || form.hasAttribute('data-no-pending')) { return; }
    if (form.target && form.target !== '_self') { return; }
    var submitter = event.submitter || null;
    // Run after the submit event: the submitter's name/value is already in the form data, and any
    // script that calls preventDefault (a cancelled confirmation, the chat form) has finished.
    setTimeout(function () {
      if (event.defaultPrevented) { return; }
      lock(form, submitter || form.querySelector('button[type="submit"], button:not([type])'));
    }, 0);
  });

  // Back/forward cache can restore a page with controls still locked: undo it.
  window.addEventListener('pageshow', function (event) {
    if (!event.persisted) { return; }
    while (touched.length) {
      var t = touched.pop();
      t.el.disabled = false;
      if (t.el.tagName === 'BUTTON') { t.el.innerHTML = t.html; } else { t.el.value = t.value; }
    }
  });
})();
