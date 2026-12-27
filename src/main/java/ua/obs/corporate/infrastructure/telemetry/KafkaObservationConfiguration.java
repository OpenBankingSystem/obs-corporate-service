package ua.obs.corporate.infrastructure.telemetry;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.kafka.config.AbstractKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/** Applies Boot observation settings to the manually constructed audit and reliable Kafka adapters. */
@Configuration(proxyBeanMethods = false)
public class KafkaObservationConfiguration {
    @Bean
    static BeanPostProcessor corporateKafkaObservations(ObjectProvider<ObservationRegistry> registries, Environment environment) {
        return new BeanPostProcessor() {
            @Override public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof KafkaTemplate<?, ?> template) {
                    template.setObservationEnabled(environment.getProperty("spring.kafka.template.observation-enabled", Boolean.class, true));
                    template.setObservationRegistry(registries.getIfUnique(() -> ObservationRegistry.NOOP));
                }
                if (bean instanceof AbstractKafkaListenerContainerFactory<?, ?, ?> factory) {
                    factory.getContainerProperties().setObservationEnabled(
                            environment.getProperty("spring.kafka.listener.observation-enabled", Boolean.class, true));
                    factory.getContainerProperties().setObservationRegistry(registries.getIfUnique(() -> ObservationRegistry.NOOP));
                }
                return bean;
            }
        };
    }
}
