package az.fitnest.order.client;

import az.fitnest.user.grpc.GetUsersByIdsRequest;
import az.fitnest.user.grpc.UserResponse;
import az.fitnest.user.grpc.UserServiceGrpc;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Reads user names from user-backend (gRPC GetUsersByIds). */
@Component
public class UserGrpcClient {

    private static final Logger log = LoggerFactory.getLogger(UserGrpcClient.class);

    @GrpcClient("user-backend")
    private UserServiceGrpc.UserServiceBlockingStub stub;

    /**
     * "First Last" per user id in one call. Display-only, so a user-backend failure
     * returns an empty map instead of failing the caller.
     */
    public Map<Long, String> fullNames(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        try {
            Map<Long, String> names = new HashMap<>();
            for (UserResponse user : stub.withDeadlineAfter(1, TimeUnit.SECONDS)
                    .getUsersByIds(GetUsersByIdsRequest.newBuilder().addAllUserIds(userIds).build())
                    .getUsersList()) {
                String name = (user.getFirstName() + " " + user.getLastName()).trim();
                if (!name.isEmpty()) {
                    names.put(user.getUserId(), name);
                }
            }
            return names;
        } catch (RuntimeException e) {
            log.warn("user-backend GetUsersByIds failed for {} ids: {}", userIds.size(), e.getMessage());
            return Map.of();
        }
    }
}
