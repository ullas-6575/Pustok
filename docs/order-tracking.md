# Order tracking, cancellation and refunds

Buyers see their orders at `/buyer/orders`, administrators all orders at `/admin/orders`; newest first, 20 per page.
Times are shown in `APP_TIMEZONE` with its offset.

## Shipment states

Each order has one shipment per seller. `order/OrderState` defines the rules.

| State | Can become | Refunding a completed payment |
| --- | --- | --- |
| PLACED | PROCESSING, CANCELLED | Cancels the shipment; stock returns |
| PROCESSING | SHIPPED, CANCELLED | Cancels the shipment; stock returns |
| SHIPPED | DELIVERED, DELIVERY_FAILED | Refused until the outcome is recorded |
| DELIVERY_FAILED | RETURNED | Money only; stock returns when RETURNED |
| DELIVERED, RETURNED, CANCELLED | final | Money only |

Entering PROCESSING or SHIPPED needs a completed payment or cash on delivery. Sellers move their own shipment to
PROCESSING or SHIPPED and may report a failed delivery and the parcel's return; they cannot record DELIVERED. An admin
can update one shipment, or all shipments of an order together when they are at the same step.

The order status shows the least advanced shipment still under way (PLACED, PROCESSING or SHIPPED; a paid order does not
show PLACED). After that: DELIVERY_FAILED while a parcel is on its way back, else DELIVERED if anything arrived, else
RETURNED, else CANCELLED.

## Cancellation

- The buyer cancels an unpaid order while every shipment is still PLACED.
- An admin cancels an unpaid order before anything is shipped.
- Expiry cancels unpaid online orders ([checkout.md](checkout.md)).

Cancellation and return restore stock, reopen used-book listings and mark commission as not due.

## Refunds

Only an admin refunds, with a reason, and only a completed payment:

- "Cancel and refund order": a paid online order of which nothing has shipped.
- "Refund shipment": one shipment, at most once. With cash on delivery only delivered shipments can be refunded.

A refund is a record in `payment_refunds`. With a simulated gateway no money moves; otherwise the page says the money has
to be returned by hand. Repeating a refund changes nothing. Buyer and seller see the amount, time and reason; admins also
see who recorded it.

Status changes are CSRF-protected POSTs that run under the order row lock. Cancellation, refunds, payment decisions,
delivery, failed delivery and return ask for confirmation in the admin's or buyer's browser.
