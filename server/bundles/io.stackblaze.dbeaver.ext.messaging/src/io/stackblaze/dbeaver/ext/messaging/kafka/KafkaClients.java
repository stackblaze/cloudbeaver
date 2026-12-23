package io.stackblaze.dbeaver.ext.messaging.kafka;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.jkiss.code.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** Creates Kafka clients that only read: no consumer group, no offset commits, no topic creation. */
final class KafkaClients {

    static final int REQUEST_TIMEOUT_MS = 10_000;
    static final int API_TIMEOUT_MS = 15_000;

    private static final int MAX_FETCH_BYTES = 8 * 1024 * 1024;

    private static final AtomicLong SEQUENCE = new AtomicLong();

    private KafkaClients() {
    }

    @NotNull
    static Admin admin(@NotNull String bootstrap) {
        return withKafkaClassLoader(() -> Admin.create(commonConfig(bootstrap)));
    }

    @NotNull
    static Consumer<byte[], byte[]> consumer(@NotNull String bootstrap) {
        Map<String, Object> config = commonConfig(bootstrap);
        // No group.id: the consumer is given its partitions, so the brokers see
        // no group, and there is nothing to commit offsets for.
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        // Opening a topic that was deleted meanwhile must not create it again.
        config.put(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG, false);
        // Retention may delete the offset a read starts at: go on with the oldest message left.
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        // Many tenants share this process, so no 50 MB answers.
        config.put(ConsumerConfig.FETCH_MAX_BYTES_CONFIG, MAX_FETCH_BYTES);
        // How long a broker holds a request at the end of a partition. Reads go
        // backwards in windows, and the next one has to wait for this answer.
        config.put(ConsumerConfig.FETCH_MAX_WAIT_MS_CONFIG, 50);
        return withKafkaClassLoader(() ->
            new KafkaConsumer<>(config, new ByteArrayDeserializer(), new ByteArrayDeserializer()));
    }

    @NotNull
    private static Map<String, Object> commonConfig(@NotNull String bootstrap) {
        Map<String, Object> config = new HashMap<>();
        config.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        // Unique, because Kafka registers one JMX bean for each client id in a process.
        config.put(CommonClientConfigs.CLIENT_ID_CONFIG, "cloudbeaver-" + SEQUENCE.incrementAndGet());
        config.put(CommonClientConfigs.REQUEST_TIMEOUT_MS_CONFIG, REQUEST_TIMEOUT_MS);
        config.put(CommonClientConfigs.DEFAULT_API_TIMEOUT_MS_CONFIG, API_TIMEOUT_MS);
        // A browser of messages has no metrics to report, neither over JMX nor to the brokers.
        config.put(CommonClientConfigs.METRIC_REPORTER_CLASSES_CONFIG, "");
        config.put(CommonClientConfigs.ENABLE_METRICS_PUSH_CONFIG, false);
        return config;
    }

    /**
     * Kafka loads the classes its configuration names through the thread's
     * context class loader, which in CloudBeaver does not see this bundle.
     */
    private static <T> T withKafkaClassLoader(@NotNull Supplier<T> factory) {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(KafkaClients.class.getClassLoader());
        try {
            return factory.get();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
