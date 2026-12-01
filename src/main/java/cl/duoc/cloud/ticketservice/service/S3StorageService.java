package cl.duoc.cloud.ticketservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

@Service
public class S3StorageService {

    private static final Logger log = LoggerFactory.getLogger(S3StorageService.class);

    private final S3Client s3Client;

    @Value("${aws.s3.bucket-name:duoc-cloud-tickets-bucket}")
    private String bucketName;

    public S3StorageService(S3Client s3Client) {
        this.s3Client = s3Client;
    }

    // Construye la clave con el formato requerido: evento123/usuarioX/ticket001.pdf
    public String buildS3Key(String eventId, String userId, String ticketId) {
        return cleanText(eventId) + "/" + cleanText(userId) + "/" + cleanText(ticketId) + ".pdf";
    }

    private String cleanText(String text) {
        if (text == null) return "general";
        return text.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    // Sube el archivo directamente a AWS S3 (sin respaldo local silencioso)
    public void uploadFile(String s3Key, byte[] data, String contentType) {
        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(s3Key)
                .contentType(contentType != null ? contentType : "application/pdf")
                .build();

        s3Client.putObject(putRequest, RequestBody.fromBytes(data));
        log.info("Archivo subido a AWS S3: s3://{}/{} ({} bytes)", bucketName, s3Key, data.length);
    }

    // Descarga el archivo directamente desde AWS S3
    public byte[] downloadFile(String s3Key) {
        GetObjectRequest getRequest = GetObjectRequest.builder()
                .bucket(bucketName)
                .key(s3Key)
                .build();

        ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getRequest);
        byte[] bytes = objectBytes.asByteArray();
        log.info("Archivo descargado desde AWS S3: s3://{}/{} ({} bytes)", bucketName, s3Key, bytes.length);
        return bytes;
    }

    // Modifica o reemplaza el archivo en AWS S3
    public void updateFile(String s3Key, byte[] newContent, String contentType) {
        uploadFile(s3Key, newContent, contentType);
        log.info("Archivo actualizado en AWS S3: s3://{}/{}", bucketName, s3Key);
    }

    // Elimina el archivo directamente desde AWS S3
    public void deleteFile(String s3Key) {
        DeleteObjectRequest deleteRequest = DeleteObjectRequest.builder()
                .bucket(bucketName)
                .key(s3Key)
                .build();

        s3Client.deleteObject(deleteRequest);
        log.info("Archivo eliminado de AWS S3: s3://{}/{}", bucketName, s3Key);
    }

    // Verifica que el bucket exista y sea accesible en AWS S3
    public boolean checkBucketConnection() {
        s3Client.headBucket(HeadBucketRequest.builder().bucket(bucketName).build());
        return true;
    }

    public String getBucketName() {
        return bucketName;
    }
}
