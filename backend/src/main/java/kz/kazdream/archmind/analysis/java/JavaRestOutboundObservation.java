package kz.kazdream.archmind.analysis.java;

record JavaRestOutboundObservation(
        String symbolKey,
        String displayName,
        String client,
        String httpMethod,
        String path,
        String target,
        String targetIdentity,
        String requestType,
        String responseType,
        String responseBodyType,
        int startLine,
        int endLine,
        boolean staticTarget,
        boolean conditional) {
}
