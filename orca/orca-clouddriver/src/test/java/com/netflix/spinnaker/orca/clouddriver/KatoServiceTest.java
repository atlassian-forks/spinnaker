package com.netflix.spinnaker.orca.clouddriver;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.netflix.spinnaker.kork.core.RetrySupport;
import com.netflix.spinnaker.kork.exceptions.IntegrationException;
import com.netflix.spinnaker.kork.retrofit.exceptions.SpinnakerNetworkException;
import com.netflix.spinnaker.orca.ExecutionContext;
import com.netflix.spinnaker.orca.clouddriver.model.OperationContext;
import java.io.InterruptedIOException;
import okhttp3.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KatoServiceTest {

  private KatoRestService katoRestService;
  private CloudDriverTaskStatusService cloudDriverTaskStatusService;
  private KatoService katoService;

  @BeforeEach
  void setUp() {
    katoRestService = mock(KatoRestService.class);
    cloudDriverTaskStatusService = mock(CloudDriverTaskStatusService.class);
    katoService =
        new KatoService(
            katoRestService, cloudDriverTaskStatusService, new RetrySupport(), new ObjectMapper());

    // Seed a minimal ExecutionContext so requestId() doesn't NPE
    ExecutionContext.set(
        new ExecutionContext(
            "app", "user", "PIPELINE", "execId-1", "stageId-1", null, null, null, 1000L));
  }

  @AfterEach
  void tearDown() {
    ExecutionContext.clear();
  }

  /**
   * Verifies that a SpinnakerNetworkException (e.g. caused by an interrupted TCP write) propagates
   * out of submitOperation() un-wrapped, so that SubmitCloudOperationTask's retry logic can catch
   * it and schedule a retry rather than failing the stage immediately.
   *
   * <p>Before the fix, the broad {@code catch (Exception e)} in submitOperation() would swallow the
   * SpinnakerNetworkException inside an IntegrationException, bypassing all retry handling.
   */
  @Test
  void submitOperation_propagatesNetworkExceptionUnwrapped() {
    Request mockRequest =
        new Request.Builder().url("http://clouddriver:7002/kubernetes/ops/deployManifest").build();
    SpinnakerNetworkException networkException =
        new SpinnakerNetworkException(new InterruptedIOException("interrupted"), mockRequest);

    when(katoRestService.submitOperation(any(), any(), any(), any())).thenThrow(networkException);

    OperationContext operation = mock(OperationContext.class);
    when(operation.getOperationType()).thenReturn("deployManifest");

    // Must throw SpinnakerNetworkException directly — not wrapped in IntegrationException
    assertThrows(
        SpinnakerNetworkException.class,
        () -> katoService.submitOperation("kubernetes", operation));
  }

  /**
   * Sanity-check: non-network exceptions (e.g. JSON parse failure) should still be wrapped in
   * IntegrationException, preserving the existing error-handling contract.
   */
  @Test
  void submitOperation_wrapsNonNetworkExceptionsAsIntegrationException() {
    // Returning null from the Retrofit call causes a NullPointerException when KatoService tries
    // to read the response body, which should be caught and wrapped.
    when(katoRestService.submitOperation(any(), any(), any(), any())).thenReturn(null);

    OperationContext operation = mock(OperationContext.class);
    when(operation.getOperationType()).thenReturn("deployManifest");

    assertThrows(
        IntegrationException.class, () -> katoService.submitOperation("kubernetes", operation));
  }
}
