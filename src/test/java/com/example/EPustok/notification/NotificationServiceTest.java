package com.example.EPustok.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class NotificationServiceTest {

    private static final String EMAIL = "reader@example.com";

    private final NotificationStore store = mock(NotificationStore.class);
    private final UserRepository users = mock(UserRepository.class);
    private final NotificationService service = new NotificationService(store, users);

    private void signedInUser(long id) throws Exception {
        User user = new User("Reader", EMAIL, "hash");
        Field field = User.class.getDeclaredField("id");
        field.setAccessible(true);
        field.set(user, id);
        when(users.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(user));
    }

    @Test void pagesAreScopedToTheCallerAndOffsetByPageSize() throws Exception {
        signedInUser(7);
        when(store.count(7)).thenReturn(41L);
        when(store.unreadCount(7)).thenReturn(3L);
        when(store.page(7, 20, 40)).thenReturn(List.of());

        NotificationPage page = service.page(EMAIL, 2);

        assertEquals(3, page.totalPages());
        assertEquals(41, page.totalItems());
        assertEquals(3, page.unread());
        verify(store).page(7, 20, 40);
    }

    @Test void negativeOrHugePageIsABadRequest() {
        for (int page : new int[] {-1, NotificationService.MAX_PAGE + 1}) {
            var error = assertThrows(ResponseStatusException.class, () -> service.page(EMAIL, page));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        }
        verifyNoInteractions(store);
    }

    @Test void markingANotificationTheCallerDoesNotOwnIsNotFound() throws Exception {
        signedInUser(7);
        when(store.markRead(7, 99)).thenReturn(false);

        var error = assertThrows(ResponseStatusException.class, () -> service.markRead(EMAIL, 99));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    @Test void unknownUserIsUnauthorized() {
        var error = assertThrows(ResponseStatusException.class, () -> service.markAllRead("gone@example.com"));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
    }

    @Test void eachTypeLinksToThePageThatShowsIt() {
        assertEquals("/buyer/orders/abc", NotificationType.ORDER_PLACED.link("abc"));
        assertEquals("/buyer/orders/abc", NotificationType.PAYMENT_COMPLETED.link("abc"));
        assertEquals("/seller/orders", NotificationType.SALE_RECEIVED.link("abc"));
        assertEquals("/seller/orders", NotificationType.SALE_PAID.link("abc"));
        assertEquals("/resell", NotificationType.EXCHANGE_ACCEPTED.link("5"));
    }
}
