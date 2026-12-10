package kz.kazdream.archmind.servicecatalog.application.port.in;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.SaveGroupCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceGroupView;

public interface ServiceGroupUseCase {

    List<ServiceGroupView> list();

    ServiceGroupView create(SaveGroupCommand command);

    ServiceGroupView update(UUID groupId, SaveGroupCommand command);

    void delete(UUID groupId);
}
