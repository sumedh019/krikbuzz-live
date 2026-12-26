package com.krikbuzz.live.websocket;

import com.krikbuzz.live.match.DeliveryLog;
import com.krikbuzz.live.match.DeliveryLog.Frame;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SubscriberTest {
    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final DeliveryLog log = mock(DeliveryLog.class);
    private final Subscriber viewer = new Subscriber(socket, log, new SocketConfig.Subscription("demo", 0, 0, 0, 0));

    @Test
    @org.junit.jupiter.api.Timeout(5)
    void repairsGapBeforeSendingLaterFrameAndSuppressesOverlappingQueueEntries() throws Exception {
        when(socket.isOpen()).thenReturn(true);
        when(log.latest("demo")).thenReturn(Optional.of(0L));
        when(log.page("demo", 0, 2)).thenReturn(List.of(new Frame(1, "one"), new Frame(2, "two")));
        var sent = new ArrayList<String>();
        doAnswer(call -> {
            sent.add(call.getArgument(0, TextMessage.class).getPayload());
            if (sent.size() == 4) viewer.stop(Subscriber.OVERLOADED);
            return null;
        }).when(socket).sendMessage(any(TextMessage.class));

        viewer.offer(new Frame(3, "three"));
        viewer.offer(new Frame(2, "two"));
        viewer.offer(new Frame(4, "four"));
        viewer.run();
        assertThat(sent).containsExactly("one", "two", "three", "four");
    }

    @Test
    void chatOverflowRetiresTheSlowViewerWithoutNetworkWrites() throws Exception {
        when(socket.isOpen()).thenReturn(true);
        for (int i = 1; i <= 65; i++) viewer.offerChat(i, "data");
        assertThat(viewer.queuedChat()).isEqualTo(64);
        verifyNoInteractions(socket);
        viewer.close();
        verify(socket).close(Subscriber.OVERLOADED);
    }

    @Test
    void queueOverflowRetiresSessionWithoutWritingOnProducerThread() throws Exception {
        when(socket.isOpen()).thenReturn(true);
        for (int i = 1; i <= 129; i++) viewer.offer(new Frame(i, "data"));
        verifyNoInteractions(socket);
        viewer.close();
        verify(socket).close(Subscriber.OVERLOADED);
    }
}
