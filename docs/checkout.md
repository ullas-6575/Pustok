# Checkout and payment

Open `/buyer/checkout` from the cart, enter recipient, phone and address, choose a payment method and place the order.
No delivery charge is applied.

## Placing the order

- Prices and stock are read again from the database. If the total differs from the one shown, nothing is written and the
  buyer is asked to review.
- The order, item price snapshots, stock reduction, closing of bought used-book listings, one shipment per seller and
  cart clearing happen in one transaction with row locks.
- Resubmitting the same checkout (same request id) returns the existing order and does not charge it again.
- Refused: an empty cart, own books, unavailable lines, more than `order.max-quantity-per-line` (20) copies of a book, a
  total above BDT 100,000,000, and a new order while `order.max-open-unpaid` (5) open orders have no completed payment.
- A used-book line stores the commission rate and amount ([architecture.md](../architecture.md#commission)).

## Payment methods

| Method | Enabled | What happens |
| --- | --- | --- |
| Cash on delivery | Always | The payment stays pending until no shipment is under way; the value of the delivered shipments is then recorded as collected, or the payment fails if nothing arrived |
| Test card | `PAYMENT_MOCK_ENABLED` | Completes at once. The card number `DECLINE` simulates a failure |
| bKash, Nagad | `PAYMENT_BKASH_ENABLED`, `PAYMENT_NAGAD_ENABLED` | A local page marked SIMULATED, where the buyer chooses success, failure or cancel |

**None of these moves money and no provider is contacted.** With a simulated method enabled, a buyer can declare their
own order paid, so never enable one where an order has real value.

The result of the simulated page is signed, expires (`payment.sandbox.callback-ttl`, 15 minutes), has to match the
order, attempt and amount, and is applied once per attempt. An admin can also confirm or fail a pending online payment
for the attempt shown on the order page.

A failed payment can be retried from the order page. Unpaid online orders are cancelled `ORDER_UNPAID_EXPIRY` (24 hours)
after their latest attempt, which returns the stock; cash on delivery orders never expire.

Next: [order-tracking.md](order-tracking.md).
