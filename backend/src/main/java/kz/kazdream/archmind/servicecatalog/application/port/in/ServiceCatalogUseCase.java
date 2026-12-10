package kz.kazdream.archmind.servicecatalog.application.port.in;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.ServiceIndexingStatusView;
import kz.kazdream.archmind.servicecatalog.application.UpdateServiceCommand;

public interface ServiceCatalogUseCase {

    ServiceCatalogView register(RegisterServiceCommand command);

    List<ServiceCatalogView> list();

    ServiceCatalogView get(UUID serviceId);

    ServiceCatalogView update(UUID serviceId, UpdateServiceCommand command);

    ServiceCatalogView changeActivation(UUID serviceId, boolean active);

    void remove(UUID serviceId);

    ServiceIndexingStatusView getIndexingStatus(UUID serviceId);
}
