# Seller fulfilment

`/seller/orders` ("Sales" in the menu) lists only the signed-in account's shipments and items, with delivery contact
details, 20 per page. It is open to BUYER accounts too, which sell used books there.

- Sellers advance PLACED to PROCESSING to SHIPPED. Processing starts only once the order is paid or is cash on delivery.
- For a shipped parcel they may report a failed delivery (with an optional reason, after a confirmation). They cannot
  mark the parcel RETURNED: only an admin does that, because it restocks the books and reopens used-book listings.
- Admins confirm DELIVERED and RETURNED, and can manage individual shipments from `/admin/orders/{id}`.
- Used-book sales show the sale price, commission and amount due to the seller, or that the commission was reversed.
- Cancelled shipments are listed only when they were refunded.

The order status follows its shipments ([order-tracking.md](order-tracking.md)). V6 created the shipments table and
backfilled it; V23 added failed delivery, return and refunds.
