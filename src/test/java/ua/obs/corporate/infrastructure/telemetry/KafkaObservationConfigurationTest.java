package ua.obs.corporate.infrastructure.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.ObservationRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class KafkaObservationConfigurationTest {
    @Test void manualKafkaAdaptersReceiveTheApplicationRegistryAndObservationSettings() {
        ObservationRegistry registry = ObservationRegistry.create();
        try (AnnotationConfigApplicationContext context = context(registry, Map.of())) {
            KafkaTemplate<?, ?> template = context.getBean(KafkaTemplate.class);
            ConcurrentKafkaListenerContainerFactory<?, ?> factory = context.getBean(ConcurrentKafkaListenerContainerFactory.class);
            assertThat(ReflectionTestUtils.getField(template, "observationEnabled")).isEqualTo(true);
            assertThat(ReflectionTestUtils.getField(template, "observationRegistry")).isSameAs(registry);
            assertThat(factory.getContainerProperties().isObservationEnabled()).isTrue();
            assertThat(factory.getContainerProperties().getObservationRegistry()).isSameAs(registry);
        }
    }
    @Test void explicitlyDisabledKafkaObservationsRemainDisabled() {
        try (AnnotationConfigApplicationContext context = context(ObservationRegistry.create(), Map.of(
                "spring.kafka.template.observation-enabled", false, "spring.kafka.listener.observation-enabled", false))) {
            assertThat(ReflectionTestUtils.getField(context.getBean(KafkaTemplate.class), "observationEnabled")).isEqualTo(false);
            assertThat(context.getBean(ConcurrentKafkaListenerContainerFactory.class).getContainerProperties().isObservationEnabled()).isFalse();
        }
    }
    private static AnnotationConfigApplicationContext context(ObservationRegistry registry, Map<String, Object> settings) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
        context.register(KafkaObservationConfiguration.class);
        context.registerBean(ObservationRegistry.class, () -> registry);
        context.registerBean(KafkaTemplate.class, () -> new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.of())));
        context.registerBean(ConcurrentKafkaListenerContainerFactory.class, ConcurrentKafkaListenerContainerFactory::new);
        context.refresh();
        return context;
    }
}
