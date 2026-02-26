package com.example.mosipauth;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.android.material.button.MaterialButton;
import com.example.mosipauth.dataObjects.CaptureRequestDeviceDetailDto;
import com.example.mosipauth.dataObjects.CaptureRequestDto;
import com.example.mosipauth.dataObjects.DiscoverRequestDto;

// QR Scanner imports
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.BarcodeView;
import com.journeyapps.barcodescanner.camera.CameraSettings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int REQUEST_DISCOVER = 1;
    private static final int REQUEST_INFO = 2;
    private static final int REQUEST_CAPTURE = 3;
    private static final int REQUEST_CAPTURE_ALL_DISCOVER = 4;
    private static final int REQUEST_CAPTURE_ALL_CAPTURE = 5;
    private static final int REQUEST_CAMERA_PERMISSION = 100;

    private String transactionId;

    // UI Components
    private LinearLayout welcomeStep, scannerStep, orderStep, loadingStep, successStep, errorStep;
    private MaterialButton btnStartScan, btnManualContinue, btnCloseScanner, btnStartAuth, btnTryAgain;
    private EditText manualOrderInput;
    private BarcodeView barcodeScanner;
    private TextView progressText, successCountdown, errorCountdown, errorDescription;
    private LinearLayout orderDetailsContainer;

    // State management
    private enum AppState {
        WELCOME, SCANNER, ORDER_INFO, LOADING, SUCCESS, ERROR
    }
    private AppState currentState = AppState.WELCOME;

    // Business logic variables
    private String appID = null;
    private String serialNo = null;
    private boolean isQRScannerActive = false;
    private JSONObject orderDetails = null;
    private ExecutorService executor;
    private Handler mainHandler;
    private Runnable countdownRunnable;

    // API endpoints
    private static final String API_ENDPOINT = "https://middleware.upanzi.net/api/v2/auth/biometric";
    private static final String ORDER_API_ENDPOINT = "https://mojashop-api.upanzi.net/api/business-service/orders/";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initializeComponents();
        setupEventListeners();
        showWelcomeState();
    }

    private void initializeComponents() {
        // Initialize executors and handlers
        executor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());

        // Initialize UI components
        welcomeStep = findViewById(R.id.welcome_step);
        scannerStep = findViewById(R.id.scanner_step);
        orderStep = findViewById(R.id.order_step);
        loadingStep = findViewById(R.id.loading_step);
        successStep = findViewById(R.id.success_step);
        errorStep = findViewById(R.id.error_step);

        // Initialize buttons
        btnStartScan = findViewById(R.id.btn_start_scan);
        btnManualContinue = findViewById(R.id.btn_manual_continue);
        btnCloseScanner = findViewById(R.id.btn_close_scanner);
        btnStartAuth = findViewById(R.id.btn_start_auth);
        btnTryAgain = findViewById(R.id.btn_try_again);

        // Initialize input fields
        manualOrderInput = findViewById(R.id.manual_order_input);

        // Initialize text views
        progressText = findViewById(R.id.progress_text);
        successCountdown = findViewById(R.id.success_countdown);
        errorCountdown = findViewById(R.id.error_countdown);
        errorDescription = findViewById(R.id.error_description);

        // Initialize containers
        orderDetailsContainer = findViewById(R.id.order_details_container);

        // Initialize scanner
        barcodeScanner = findViewById(R.id.barcode_scanner);
        setupQRScanner();
    }

    private void setupEventListeners() {
        btnStartScan.setOnClickListener(v -> {
            if (checkCameraPermission()) {
                showScannerState();
            } else {
                requestCameraPermission();
            }
        });

        btnManualContinue.setOnClickListener(v -> {
            String orderNumber = manualOrderInput.getText().toString().trim();
            if (validateOrderNumber(orderNumber)) {
                // Fetch order details using the order number
                showLoadingState();
                progressText.setText("Loading order details...");
                fetchOrderDetails(orderNumber);
            } else {
                showToast("Please enter a valid order number");
                manualOrderInput.requestFocus();
            }
        });

        btnCloseScanner.setOnClickListener(v -> showWelcomeState());

        btnStartAuth.setOnClickListener(v -> {
            if (orderDetails != null) {
                try {
                    String uin = orderDetails.getString("uin");
                    startAuthenticationProcess(uin);
                } catch (Exception e) {
                    showErrorState("Failed to extract UIN from order details");
                }
            }
        });

        btnTryAgain.setOnClickListener(v -> {
            cancelCountdown();
            showWelcomeState();
        });
    }

    private void setupQRScanner() {
        CameraSettings settings = new CameraSettings();
        settings.setRequestedCameraId(1); // Use back camera for better QR scanning
        barcodeScanner.setCameraSettings(settings);
    }

    // State Management Methods
    private void showWelcomeState() {
        setCurrentState(AppState.WELCOME);
        hideAllSteps();
        welcomeStep.setVisibility(View.VISIBLE);

        // Clear previous data
        manualOrderInput.setText("");
        orderDetails = null;
        appID = null;
        serialNo = null;

        // Stop scanner if active
        if (isQRScannerActive) {
            barcodeScanner.pause();
            isQRScannerActive = false;
        }

        cancelCountdown();
    }

    private void showScannerState() {
        setCurrentState(AppState.SCANNER);
        hideAllSteps();
        scannerStep.setVisibility(View.VISIBLE);
        startQRScanner();
    }

    private void showOrderInfoState() {
        setCurrentState(AppState.ORDER_INFO);
        hideAllSteps();
        orderStep.setVisibility(View.VISIBLE);
        populateOrderDetails();
    }

    private void showLoadingState() {
        setCurrentState(AppState.LOADING);
        hideAllSteps();
        loadingStep.setVisibility(View.VISIBLE);
        progressText.setText("Processing biometric data...");
    }

    private void showSuccessState() {
        setCurrentState(AppState.SUCCESS);
        hideAllSteps();
        successStep.setVisibility(View.VISIBLE);
        startCountdown(successCountdown, 5, this::showWelcomeState);
    }

    private void showErrorState(String errorMessage) {
        setCurrentState(AppState.ERROR);
        hideAllSteps();
        errorStep.setVisibility(View.VISIBLE);
        errorDescription.setText(errorMessage);
        startCountdown(errorCountdown, 10, this::showWelcomeState);
    }

    private void hideAllSteps() {
        welcomeStep.setVisibility(View.GONE);
        scannerStep.setVisibility(View.GONE);
        orderStep.setVisibility(View.GONE);
        loadingStep.setVisibility(View.GONE);
        successStep.setVisibility(View.GONE);
        errorStep.setVisibility(View.GONE);
    }

    private void setCurrentState(AppState state) {
        this.currentState = state;
    }

    // QR Scanner Methods
    private boolean checkCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermission() {
        ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                showScannerState();
            } else {
                showToast("Camera permission is required to scan QR codes");
            }
        }
    }

    private void startQRScanner() {
        if (!isQRScannerActive) {
            barcodeScanner.decodeContinuous(new BarcodeCallback() {
                @Override
                public void barcodeResult(BarcodeResult result) {
                    handleQRScanResult(result.getText());
                }

                @Override
                public void possibleResultPoints(List<com.google.zxing.ResultPoint> resultPoints) {
                    // Optional: Handle possible result points for UI feedback
                }
            });

            barcodeScanner.resume();
            isQRScannerActive = true;
        }
    }

    private void handleQRScanResult(String scannedText) {
        if (scannedText == null || scannedText.trim().isEmpty()) {
            return;
        }

        // Stop scanning immediately
        barcodeScanner.pause();
        isQRScannerActive = false;

        // Extract order ID from scanned text
        String orderId = extractOrderId(scannedText);
        if (orderId != null) {
            showLoadingState();
            progressText.setText("Loading order details...");
            fetchOrderDetails(orderId);
        } else {
            // If we can't extract an order ID, check if the scanned text itself looks like an order number
            if (validateOrderNumber(scannedText)) {
                showLoadingState();
                progressText.setText("Loading order details...");
                fetchOrderDetails(scannedText);
            } else {
                showToast("Invalid QR code. Please scan a valid order QR code.");
                showWelcomeState();
            }
        }
    }

    // Order Management Methods
    private String extractOrderId(String scannedText) {
        if (scannedText == null || scannedText.trim().isEmpty()) {
            return null;
        }

        String text = scannedText.trim();

        // If it's a URL, try to extract order ID from it
        if (text.startsWith("http://") || text.startsWith("https://")) {
            try {
                Uri uri = Uri.parse(text);
                String orderIdFromPath = uri.getLastPathSegment();
                String orderIdFromQuery = uri.getQueryParameter("orderId");

                if (orderIdFromQuery != null && !orderIdFromQuery.isEmpty()) {
                    return orderIdFromQuery;
                } else if (orderIdFromPath != null && !orderIdFromPath.isEmpty()) {
                    return orderIdFromPath;
                }
            } catch (Exception e) {
                // URL parsing failed
            }
        }

        // If it looks like an order ID (alphanumeric, reasonable length)
        if (text.length() > 5 && text.length() < 50 && text.matches("[a-zA-Z0-9-_]+")) {
            return text;
        }

        return null;
    }

    private void fetchOrderDetails(String orderId) {
        executor.execute(() -> {
            try {
//                String token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJ1c2VySWQiOiI2NTEyYzNiYjM5ZmQ3ZmY5NzEzOTY0ZTciLCJlbWFpbCI6ImRuZ2Fib0BhbmRyZXcuY211LmVkdSIsImZ1bGxOYW1lIjoiRGlkaWVyIE5nYWJvIiwidWluIjoiMjAxMzc1MTg2NSIsInJvbGUiOiJhZG1pbiIsImlhdCI6MTc2MTU3NTg5NCwiZXhwIjoxNzYyMDA3ODk0fQ.P_o9ZTjCdTov85N20Xuarx8rUs52VitiCU9o5blNYEg";

                URL url = new URL(ORDER_API_ENDPOINT + orderId);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Content-Type", "application/json");
//                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(10000);

                int responseCode = connection.getResponseCode();
                StringBuilder response = new StringBuilder();

                try (BufferedReader br = new BufferedReader(new InputStreamReader(
                        responseCode >= 200 && responseCode < 300
                                ? connection.getInputStream()
                                : connection.getErrorStream(),
                        StandardCharsets.UTF_8))) {
                    String responseLine;
                    while ((responseLine = br.readLine()) != null) {
                        response.append(responseLine.trim());
                    }
                }

                mainHandler.post(() -> {
                    if (responseCode == 200) {
                        try {
                            orderDetails = new JSONObject(response.toString());
                            showOrderInfoState();
                        } catch (Exception e) {
                            showErrorState("Error parsing order details");
                        }
                    } else if (responseCode == 404) {
                        showErrorState("Order not found. Please check the QR code.");
                    } else {
                        showErrorState("Failed to fetch order details. Please try again.");
                    }
                });

            } catch (Exception e) {
                mainHandler.post(() -> {
                    showErrorState("Network error. Please check your connection and try again.");
                });
            }
        });
    }

    private void populateOrderDetails() {
        if (orderDetails == null || orderDetailsContainer == null) {
            return;
        }

        orderDetailsContainer.removeAllViews();

        try {
            addOrderDetailRow("Student UIN:", orderDetails.optString("uin", "N/A"));
            addOrderDetailRow("Order #:", orderDetails.optString("orderNumber", "N/A"));
            addOrderDetailRow("Total:", "UPD" + orderDetails.optString("totalAmount", "0.00"));

            if (orderDetails.has("items")) {
                JSONArray items = orderDetails.getJSONArray("items");
                StringBuilder itemsList = new StringBuilder();
                for (int i = 0; i < items.length(); i++) {
                    if (i > 0) itemsList.append(", ");
                    JSONObject item = items.getJSONObject(i);
                    itemsList.append(item.optString("name", "Item"));
                }
                addOrderDetailRow("Items:", itemsList.toString());
            }
        } catch (Exception e) {
            addOrderDetailRow("Error:", "Unable to display order details");
        }
    }

    private void addOrderDetailRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView labelView = new TextView(this);
        labelView.setText(label);
//        labelView.setTextStyle(android.graphics.Typeface.BOLD);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.4f));

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f));

        row.addView(labelView);
        row.addView(valueView);
        orderDetailsContainer.addView(row);
    }

    // Authentication Methods
    private void startAuthenticationProcess(String uin) {
        showLoadingState();
        progressText.setText("Starting authentication...");

        // Start the discover process
        executor.execute(() -> {
            try {
                Thread.sleep(1000); // Small delay for UI feedback
                mainHandler.post(this::discoverBiometricDevices);
            } catch (InterruptedException e) {
                mainHandler.post(() -> showErrorState("Authentication process interrupted"));
            }
        });
    }

    @SuppressLint("NewApi")
    private void discoverBiometricDevices() {
        Intent intent = new Intent();
        intent.setAction("io.sbi.device");

        PackageManager packageManager = this.getPackageManager();
        List<ResolveInfo> activities = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);

        if (activities.size() > 0) {
            DiscoverRequestDto discoverRequestDto = new DiscoverRequestDto();
            discoverRequestDto.type = "finger";
            try {
                intent.putExtra("input", new ObjectMapper().writeValueAsBytes(discoverRequestDto));
                startActivityForResult(intent, REQUEST_CAPTURE_ALL_DISCOVER);
                mainHandler.post(() -> progressText.setText("Discovering biometric devices..."));
            } catch (JsonProcessingException e) {
                showErrorState("Error preparing biometric discovery");
            }
        } else {
            showErrorState("No biometric apps found. Please install a compatible biometric app.");
        }
    }

    // Activity Result Handling
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_CAPTURE_ALL_DISCOVER) {
            handleDiscoverResponse(resultCode, data);
        } else if (requestCode == REQUEST_INFO) {
            handleInfoResponse(resultCode, data);
        } else if (requestCode == REQUEST_CAPTURE_ALL_CAPTURE) {
            handleCaptureResponse(resultCode, data);
        }
    }

    private void handleDiscoverResponse(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null && data.hasExtra("response")) {
            try {
                byte[] responseBytes = data.getByteArrayExtra("response");
                String response = new String(responseBytes);
                JSONArray respJsonArray = new JSONArray(response);
                JSONObject respJsonObject = respJsonArray.getJSONObject(0);
                JSONObject errorObject = respJsonObject.getJSONObject("error");

                if (errorObject.getInt("errorCode") == 0) {
                    appID = respJsonObject.getString("callbackId");
                    mainHandler.post(() -> progressText.setText("Getting device information..."));
                    getDeviceInfo();
                } else {
                    showErrorState("Biometric device discovery failed: " + errorObject.toString());
                }
            } catch (Exception e) {
                showErrorState("Error processing device discovery response");
            }
        } else {
            showErrorState("Biometric device discovery was cancelled or failed");
        }
    }

    private void getDeviceInfo() {
        Intent intent = new Intent();
        intent.setAction(appID + ".Info");

        PackageManager packageManager = this.getPackageManager();
        List<ResolveInfo> activities = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);

        if (activities.size() > 0) {
            startActivityForResult(intent, REQUEST_INFO);
        } else {
            showErrorState("Device info retrieval failed");
        }
    }

    private void handleInfoResponse(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null && data.hasExtra("response")) {
            try {
                byte[] responseBytes = data.getByteArrayExtra("response");
                String response = new String(responseBytes);
                JSONArray respJsonArray = new JSONArray(response);
                JSONObject errorObject = respJsonArray.getJSONObject(0).getJSONObject("error");

                if (errorObject.getInt("errorCode") == 0) {
                    String deviceInfo = (respJsonArray.getJSONObject(0)).getString("deviceInfo");
                    byte[] payload = getPayloadBuffer(deviceInfo);
                    JSONObject infoObject = new JSONObject(new String(payload));
                    String digitalId = infoObject.getString("digitalId");
                    byte[] digitalIdPayload = getPayloadBuffer(digitalId);
                    JSONObject digitalIdObj = new JSONObject(new String(digitalIdPayload));
                    serialNo = digitalIdObj.getString("serialNo");

                    mainHandler.post(() -> progressText.setText("Capturing biometric data..."));
                    performCapture();
                } else {
                    showErrorState("Device info retrieval failed");
                }
            } catch (Exception e) {
                showErrorState("Error processing device info response");
            }
        } else {
            showErrorState("Device info retrieval was cancelled or failed");
        }
    }

    private void performCapture() {
        Intent intent = new Intent();
        intent.setAction(appID + ".Capture");

        PackageManager packageManager = this.getPackageManager();
        List<ResolveInfo> activities = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);

        if (activities.size() > 0) {
            if (serialNo == null) {
                showErrorState("Device serial number not available");
                return;
            }

            CaptureRequestDto captureRequestDto = new CaptureRequestDto();

            String currentTime = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                currentTime = Instant.now().toString();
            }

            transactionId = generateRandomTransactionId();
            captureRequestDto.captureTime = currentTime;
            captureRequestDto.env = "Staging";
            captureRequestDto.purpose = "Auth";
            captureRequestDto.specVersion = "0.9.5";
            captureRequestDto.timeout = 10000;
            captureRequestDto.domainUri = "https://api-internal.mosip.mosipcmuafrica.me";
            captureRequestDto.transactionId = transactionId;

            CaptureRequestDeviceDetailDto bio = new CaptureRequestDeviceDetailDto();
            bio.bioSubType = new String[]{"UNKNOWN"};
            bio.deviceId = serialNo;
            bio.deviceSubId = "0";
            bio.type = "Finger";
            bio.previousHash = "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855";
            bio.count = 1;
            bio.requestedScore = 40;

            List<CaptureRequestDeviceDetailDto> bioList = new ArrayList<>();
            bioList.add(bio);
            captureRequestDto.mosipBioRequest = bioList;
            captureRequestDto.customOpts = null;

            try {
                intent.putExtra("input", new ObjectMapper().writeValueAsBytes(captureRequestDto));
                startActivityForResult(intent, REQUEST_CAPTURE_ALL_CAPTURE);
            } catch (JsonProcessingException e) {
                showErrorState("Error preparing biometric capture");
            }
        } else {
            showErrorState("Biometric capture app not found");
        }
    }

    private void handleCaptureResponse(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            try {
                Uri uri = data.getParcelableExtra("response");
                if (uri != null) {
                    StringBuilder total = new StringBuilder();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(
                            getContentResolver().openInputStream(uri)))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            total.append(line).append('\n');
                        }
                    }

                    String response = total.toString();
                    JSONObject responseObject = new JSONObject(response);

                    if (responseObject.has("biometrics")) {
                        JSONArray biometricsArray = responseObject.getJSONArray("biometrics");
                        JSONObject errObject = (biometricsArray.getJSONObject(0)).getJSONObject("error");

                        if (errObject.getInt("errorCode") == 0) {
                            mainHandler.post(() -> progressText.setText("Sending authentication data..."));
                            sendBiometricDataToEndpoint(response);
                        } else {
                            showErrorState("Biometric capture failed: " + errObject.toString());
                        }
                    } else {
                        showErrorState("Invalid biometric response format");
                    }
                } else {
                    showErrorState("Biometric capture response not found");
                }
            } catch (Exception e) {
                showErrorState("Error processing biometric capture response");
            }
        } else {
            showErrorState("Biometric capture was cancelled or failed");
        }
    }

    // API Communication
    private void sendBiometricDataToEndpoint(String biometricData) {
        executor.execute(() -> {
            try {
                JSONObject biometricResponse = new JSONObject(biometricData);
                JSONArray biometricsArray = biometricResponse.getJSONArray("biometrics");

                JSONObject payload = new JSONObject();

                // Use UIN from order details (now both QR and manual input go through order fetching)
                String uin = "";
                if (orderDetails != null && orderDetails.has("uin")) {
                    uin = orderDetails.getString("uin");
                } else {
                    throw new Exception("UIN not found in order details");
                }

                payload.put("uid", uin);
                payload.put("transactionId", transactionId);
                payload.put("data", biometricsArray);

                // Add metadata if order details available
                if (orderDetails != null) {
                    JSONObject metadata = new JSONObject();
                    metadata.put("callback", "https://mojashop-api-internal-sa.upanzi.net/api/business-service/webhooks/auth-middleware-callback");
                    metadata.put("userId", orderDetails.getString("userId"));
                    metadata.put("programId", orderDetails.getString("programId"));
                    metadata.put("orderNumber", orderDetails.getString("orderNumber"));
                    metadata.put("orderId", orderDetails.getString("_id"));
                    metadata.put("deviceId", orderDetails.getString("deviceId"));
                    metadata.put("authenticator", "Mojashop");
                    payload.put("metadata", metadata);
                }

                // Make HTTP request
                URL url = new URL(API_ENDPOINT);
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("secrets", "iZ5oiAX4t2eklaidlNxRanpWfAR5x8BmHNprFVAp4mqVK1jnhApXxwRSevrtgIdx2EmV46qDLVbX4zENxz2Za3G6VpN3ZMztiD5VeNCbf1PAVhRWGXqOkvpOfiWJXPWROSJjNE0wVnxWahETchIylulKuFi0cU5u_-MRKDVK6lOLbGNVRP0frnDgUZBKm_MwU-x3EjUkAwaIQJZxMDOTfmOFnlfsZroTpezigC8b1S3yXakHSj4yYGAY9gtWtAwumAb52PFPdsHEzS0D_Ie1Moknr4B3jIisZTkvw5DL9sdEYl0yOwqzj5t9uElaiTn7Mu0G9DRhDI19yAnU8Ebw3aICBN0yJMRZjyZYmRwquop3zpyKmIPTTadBfdrAExxbNG7nei9shnitMrXCn0pIw_I3nwYMEBGT12ckK8TG9H2pu2LsmvrcnMuJkkeHombNzeebnqPEKZZjUt2oqMFAOlu1lmB7FsbUcjvvFHVDh6BZyEouu7WcC8G8PEzqha9v");
                connection.setRequestProperty("Accept", "application/json");
                connection.setDoOutput(true);

                String jsonPayload = payload.toString();
                try (OutputStream os = connection.getOutputStream()) {
                    byte[] input = jsonPayload.getBytes(StandardCharsets.UTF_8);
                    os.write(input, 0, input.length);
                }

                int responseCode = connection.getResponseCode();
                StringBuilder response = new StringBuilder();

                try (BufferedReader br = new BufferedReader(new InputStreamReader(
                        responseCode >= 200 && responseCode < 300
                                ? connection.getInputStream()
                                : connection.getErrorStream(),
                        StandardCharsets.UTF_8))) {
                    String responseLine;
                    while ((responseLine = br.readLine()) != null) {
                        response.append(responseLine.trim());
                    }
                }

                mainHandler.post(() -> {
                    try {
                        JSONObject responseJson = new JSONObject(response.toString());
                        if (responseJson.has("mosip")) {
                            JSONObject mosipData = responseJson.getJSONObject("mosip");
                            boolean authStatus = mosipData.optBoolean("authStatus", false);

                            if (authStatus) {
                                showSuccessState();
                            } else {
                                String errorDetails = "";
                                if (mosipData.has("errors")) {
                                    JSONArray errors = mosipData.getJSONArray("errors");
                                    StringBuilder errorBuilder = new StringBuilder();
                                    for (int i = 0; i < errors.length(); i++) {
                                        JSONObject error = errors.getJSONObject(i);
                                        errorBuilder.append(error.optString("errorCode", "")).append(": ")
                                                .append(error.optString("errorMessage", ""));
                                        if (i < errors.length() - 1) {
                                            errorBuilder.append("\n");
                                        }
                                    }
                                    errorDetails = errorBuilder.toString();
                                }
                                showErrorState(errorDetails.isEmpty() ? "Authentication failed" : errorDetails);
                            }
                        } else {
                            showErrorState("Invalid authentication response format");
                        }
                    } catch (Exception e) {
                        showErrorState("Failed to parse authentication response");
                    }
                });

            } catch (Exception e) {
                mainHandler.post(() -> {
                    showErrorState("Network error: " + e.getMessage());
                });
            }
        });
    }

    // Utility Methods
    private boolean validateOrderNumber(String orderNumber) {
        if (orderNumber == null || orderNumber.trim().isEmpty()) {
            return false;
        }
        String cleaned = orderNumber.trim();
        // Order numbers should be alphanumeric and reasonable length (5-50 characters)
        return cleaned.length() >= 3 && cleaned.length() <= 50 && cleaned.matches("[a-zA-Z0-9-_]+");
    }

    private boolean validateUIN(String uin) {
        if (uin == null || uin.trim().isEmpty()) {
            return false;
        }
        String cleanedUIN = uin.replaceAll("[^0-9]", "");
        return cleanedUIN.length() >= 10 && cleanedUIN.length() <= 15;
    }

    @SuppressLint("NewApi")
    public byte[] getPayloadBuffer(String responseToken) {
        byte[] payLoad = null;
        try {
            String[] responseTokenArray = responseToken.split("\\.");
            payLoad = java.util.Base64.getUrlDecoder().decode(responseTokenArray[1]);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return payLoad;
    }

    public static String generateRandomTransactionId() {
        Random random = new Random();
        long transactionId = 1000000000L + (long) (random.nextDouble() * 9000000000L);
        return String.valueOf(transactionId);
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // Countdown Methods
    private void startCountdown(TextView countdownView, int seconds, Runnable onComplete) {
        cancelCountdown();

        countdownRunnable = new Runnable() {
            private int remaining = seconds;

            @Override
            public void run() {
                if (remaining > 0) {
                    countdownView.setText(String.valueOf(remaining));
                    remaining--;
                    mainHandler.postDelayed(this, 1000);
                } else {
                    onComplete.run();
                }
            }
        };

        mainHandler.post(countdownRunnable);
    }

    private void cancelCountdown() {
        if (countdownRunnable != null) {
            mainHandler.removeCallbacks(countdownRunnable);
            countdownRunnable = null;
        }
    }

    // Lifecycle Methods
    @Override
    protected void onResume() {
        super.onResume();
        if (currentState == AppState.SCANNER && isQRScannerActive) {
            barcodeScanner.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isQRScannerActive) {
            barcodeScanner.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // Clean up resources
        if (executor != null && !executor.isShutdown()) {
            executor.shutdown();
        }

        if (barcodeScanner != null) {
            barcodeScanner.pause();
        }

        cancelCountdown();
    }

    @Override
    public void onBackPressed() {
        // Handle back button based on current state
        switch (currentState) {
            case SCANNER:
                showWelcomeState();
                break;
            case ORDER_INFO:
                showWelcomeState();
                break;
            case LOADING:
                // Don't allow back during authentication
                showToast("Authentication in progress, please wait...");
                break;
            case SUCCESS:
            case ERROR:
                cancelCountdown();
                showWelcomeState();
                break;
            default:
                super.onBackPressed();
                break;
        }
    }
}