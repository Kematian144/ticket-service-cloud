package cl.duoc.cloud.ticketservice.service;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
public class EfsStorageService {

    private static final Logger log = LoggerFactory.getLogger(EfsStorageService.class);

    @Value("${storage.efs.path:/app/efs}")
    private String configuredEfsPath;

    private Path efsDirectory;

    @PostConstruct
    public void init() {
        efsDirectory = Paths.get(configuredEfsPath).toAbsolutePath().normalize();
        try {
            if (!Files.exists(efsDirectory)) {
                Files.createDirectories(efsDirectory);
            }
            if (!Files.isWritable(efsDirectory)) {
                throw new IllegalStateException("El directorio EFS no tiene permisos de escritura: " + efsDirectory);
            }
            log.info("Almacenamiento EFS listo en: {}", efsDirectory);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo inicializar el directorio EFS en " + efsDirectory, e);
        }
    }

    // Guarda el archivo de ticket temporalmente en el montaje EFS
    public String saveTicketFile(String filename, byte[] content) throws IOException {
        Path filePath = efsDirectory.resolve(filename);
        Files.write(filePath, content);
        log.info("Ticket guardado en EFS: {}", filePath.toAbsolutePath());
        return filePath.toAbsolutePath().toString();
    }

    // Lee el archivo directamente desde el montaje EFS
    public byte[] readTicketFile(String filename) throws IOException {
        Path filePath = efsDirectory.resolve(filename);
        if (!Files.exists(filePath)) {
            throw new IOException("El archivo " + filename + " no existe en EFS: " + filePath);
        }
        byte[] data = Files.readAllBytes(filePath);
        log.info("Ticket leido desde EFS ({} bytes): {}", data.length, filePath.toAbsolutePath());
        return data;
    }

    // Elimina el archivo temporal de EFS
    public boolean deleteTicketFile(String filename) {
        try {
            Path filePath = efsDirectory.resolve(filename);
            boolean deleted = Files.deleteIfExists(filePath);
            if (deleted) {
                log.info("Archivo borrado de EFS: {}", filePath.toAbsolutePath());
            }
            return deleted;
        } catch (IOException e) {
            log.warn("No se pudo borrar el archivo {} de EFS: {}", filename, e.getMessage());
            return false;
        }
    }

    public boolean fileExists(String filename) {
        return Files.exists(efsDirectory.resolve(filename));
    }

    public String getEfsDirectoryPath() {
        return efsDirectory != null ? efsDirectory.toAbsolutePath().toString() : configuredEfsPath;
    }
}
