# Shopping cart

Accounts with BUYER or MERCHANT open `/buyer/cart`. Books are added from the home page, the catalog or a book's page;
used books that are for sale are added from the catalog.

- New books: adding again raises the quantity. At most `order.max-quantity-per-line` (default 20) copies of one book,
  never more than the stock, and only books of an enabled, approved seller.
- Used books: one copy, only an available resale listing of an enabled account.
- Own books and listings are refused.
- All writes are POSTs with CSRF protection, scoped to the signed-in user. A user's cart changes are serialized by a row
  lock.
- The total uses current database prices and leaves out lines that are no longer available. Such lines are shown with a
  warning and have to be removed before checkout.
- The cart does not reserve or reduce stock; checkout does.

Tables: `cart_item` (V4) and `resell_cart_item` (V8). Next step: [checkout.md](checkout.md).
