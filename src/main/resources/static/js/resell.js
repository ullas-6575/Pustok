// The "create a listing" form: an exchange asks for the wanted book instead of a price and a category.
(function () {
  var listingType = document.getElementById('listingType');
  if (!listingType) { return; }

  listingType.addEventListener('change', function () {
    var exchange = listingType.value === 'EXCHANGE';
    var priceInput = document.getElementById('priceInput');
    var categoryInput = document.getElementById('categoryInput');

    document.getElementById('commissionHint').hidden = exchange;
    document.getElementById('categoryField').hidden = exchange;
    document.getElementById('priceField').hidden = exchange;
    document.getElementById('desiredBookField').hidden = !exchange;
    categoryInput.required = !exchange;
    priceInput.required = !exchange;
    if (exchange) {
      categoryInput.value = '';
      priceInput.value = '';
    }
  });
})();
