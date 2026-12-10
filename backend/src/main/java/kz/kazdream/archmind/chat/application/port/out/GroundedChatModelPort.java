package kz.kazdream.archmind.chat.application.port.out;

import kz.kazdream.archmind.chat.application.GroundedModelRequest;
import kz.kazdream.archmind.chat.application.GroundedModelResponse;

public interface GroundedChatModelPort {

    GroundedModelResponse answer(GroundedModelRequest request);
}
