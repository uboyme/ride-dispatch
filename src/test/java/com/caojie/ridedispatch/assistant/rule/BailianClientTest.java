package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class BailianClientTest {

    @Test
    void retriesOnlyWhenTheRequestWasNeverSent() {
        assertThat(retries(new SocketTimeoutException("Connect timed out"))).isTrue();   // 评测时真遇到的那一种
        assertThat(retries(new ConnectException("Connection refused"))).isTrue();

        assertThat(retries(new SocketTimeoutException("Read timed out"))).isFalse();     // 对方慢，再等一遍没用
        assertThat(retries(new IOException("Connection reset"))).isFalse();              // 可能已经发出去了
        assertThat(retries(new SocketTimeoutException())).isFalse();                     // 没写原因也不能报空指针
    }

    private static boolean retries(IOException cause) {
        return BailianClient.neverConnected(new ResourceAccessException("I/O error", cause));
    }
}
