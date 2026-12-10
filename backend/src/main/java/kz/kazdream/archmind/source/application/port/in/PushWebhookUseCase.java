package kz.kazdream.archmind.source.application.port.in;

import kz.kazdream.archmind.source.application.PushWebhookResult;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;

public interface PushWebhookUseCase {

    PushWebhookResult receive(
            SourceProvider provider,
            String eventType,
            SourceDeliveryContext delivery,
            String payload);
}
