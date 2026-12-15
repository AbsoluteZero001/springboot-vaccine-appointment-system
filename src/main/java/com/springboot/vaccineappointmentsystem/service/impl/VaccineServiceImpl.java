package com.springboot.vaccineappointmentsystem.service.impl;

import com.springboot.vaccineappointmentsystem.entity.Vaccine;
import com.springboot.vaccineappointmentsystem.repository.VaccineRepository;
import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import com.springboot.vaccineappointmentsystem.service.VaccineService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@Transactional
public class VaccineServiceImpl implements VaccineService {

    @Autowired
    private VaccineRepository vaccineRepository;

    @Autowired
    private FileStorageService fileStorageService;
    @Autowired
    private EntityManager entityManager;

    private static final int STOCK_RETRY_MAX = 3;

    @Override
    public List<Vaccine> getAllVaccines() {
        return vaccineRepository.findAll();
    }

    @Override
    public List<Vaccine> getAvailableVaccines() {
        return vaccineRepository.findByAvailableTrue();
    }

    @Override
    public Optional<Vaccine> getVaccineById(Long id) {
        return vaccineRepository.findById(id);
    }

    @Override
    public Vaccine createVaccine(Vaccine vaccine) {
        if (vaccine.getStockQuantity() == null) {
            vaccine.setStockQuantity(0);
        } else if (vaccine.getStockQuantity() < 0) {
            throw new RuntimeException("库存数量不能为负数");
        }
        return vaccineRepository.save(vaccine);
    }

    @Override
    public Vaccine updateVaccine(Long id, Vaccine vaccineDetails) {
        Vaccine vaccine = vaccineRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("未找到疫苗，ID: " + id));
        if (vaccineDetails.getName() != null) {
            vaccine.setName(vaccineDetails.getName());
        }
        if (vaccineDetails.getManufacturer() != null) {
            vaccine.setManufacturer(vaccineDetails.getManufacturer());
        }
        if (vaccineDetails.getDescription() != null) {
            vaccine.setDescription(vaccineDetails.getDescription());
        }
        if (vaccineDetails.getStockQuantity() != null) {
            vaccine.setStockQuantity(vaccineDetails.getStockQuantity());
        }
        if (vaccineDetails.getAvailable() != null) {
            vaccine.setAvailable(vaccineDetails.getAvailable());
        }
        if (vaccineDetails.getImageUrl() != null) {
            // Check if image URL is being changed
            String oldImageUrl = vaccine.getImageUrl();
            String newImageUrl = vaccineDetails.getImageUrl();
            if (!newImageUrl.equals(oldImageUrl)) {
                // Delete old image file if exists
                if (oldImageUrl != null && oldImageUrl.startsWith("/uploads/")) {
                    try {
                        String oldFilename = oldImageUrl.substring("/uploads/".length());
                        fileStorageService.deleteFile(oldFilename);
                    } catch (Exception e) {
                        System.err.println("Failed to delete old image file for vaccine " + id + ": " + e.getMessage());
                    }
                }
                vaccine.setImageUrl(newImageUrl);
            }
        }
        if (vaccineDetails.getCategory() != null) {
            vaccine.setCategory(vaccineDetails.getCategory());
        }
        if (vaccineDetails.getBrand() != null) {
            vaccine.setBrand(vaccineDetails.getBrand());
        }
        if (vaccineDetails.getDosage() != null) {
            vaccine.setDosage(vaccineDetails.getDosage());
        }
        if (vaccineDetails.getTechnique() != null) {
            vaccine.setTechnique(vaccineDetails.getTechnique());
        }
        if (vaccineDetails.getScheduleInfo() != null) {
            vaccine.setScheduleInfo(vaccineDetails.getScheduleInfo());
        }
        if (vaccineDetails.getDosesRequired() != null) {
            vaccine.setDosesRequired(vaccineDetails.getDosesRequired());
        }
        if (vaccineDetails.getAgeRange() != null) {
            vaccine.setAgeRange(vaccineDetails.getAgeRange());
        }
        if (vaccineDetails.getTargetDisease() != null) {
            vaccine.setTargetDisease(vaccineDetails.getTargetDisease());
        }
        return vaccineRepository.save(vaccine);
    }

    @Override
    public void deleteVaccine(Long id) {
        Vaccine vaccine = vaccineRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("未找到疫苗，ID: " + id));
        // Delete associated local upload file if exists
        if (vaccine.getImageUrl() != null && vaccine.getImageUrl().startsWith("/uploads/")) {
            try {
                // Extract filename from URL (format: /uploads/filename)
                String imageUrl = vaccine.getImageUrl();
                String filename = imageUrl.substring("/uploads/".length());
                fileStorageService.deleteFile(filename);
            } catch (Exception e) {
                // Log warning but continue with deletion
                System.err.println("Failed to delete image file for vaccine " + id + ": " + e.getMessage());
            }
        }
        vaccineRepository.deleteById(id);
    }

    @Override
    public Vaccine updateStock(Long id, Integer quantity) {
        if (quantity < 0) {
            throw new RuntimeException("库存数量不能为负数");
        }
        Vaccine vaccine = vaccineRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("未找到疫苗，ID: " + id));
        for (int i = 0; i < STOCK_RETRY_MAX; i++) {
            try {
                vaccine.setStockQuantity(quantity);
                return vaccineRepository.saveAndFlush(vaccine);
            } catch (OptimisticLockException e) {
                if (i == STOCK_RETRY_MAX - 1) throw new RuntimeException("库存更新冲突，请重试");
                entityManager.refresh(vaccine);
            }
        }
        throw new RuntimeException("库存更新失败");
    }

    @Override
    public Vaccine toggleAvailability(Long id, Boolean available) {
        Vaccine vaccine = vaccineRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("未找到疫苗，ID: " + id));
        vaccine.setAvailable(available);
        return vaccineRepository.save(vaccine);
    }

    @Override
    public List<Vaccine> searchVaccinesByName(String name) {
        return vaccineRepository.findByNameContainingIgnoreCase(name);
    }
}