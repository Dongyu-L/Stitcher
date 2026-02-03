/*-
 * #%L
 * Multiview stitching of large datasets.
 * %%
 * Copyright (C) 2025 Ding Lab at UT Dallas.
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 2 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-2.0.html>.
 * #L%
 */

package net.preibisch.stitcher.plugin;
import java.util.Vector;
import mpicbg.models.PointMatch;
import net.imglib2.realtransform.AffineTransform3D;
import net.preibisch.legacy.io.IOFunctions;

public class All_Freedom_Matrix {

    private double learningRate;
    private int maxIterations;
    private double RMSThreshold;
    private int pairIdx;
    private int patienceWindow = 100000;  // Check every N iterations
    private double minDelta = 0.0001;

    public All_Freedom_Matrix(double learningRate, int maxIterations, double RMSThreshold, int pairIdx) {
        this.learningRate = learningRate;
        this.maxIterations = maxIterations;
        this.RMSThreshold = RMSThreshold;
        this.pairIdx = pairIdx;  //Todo: Exclude pairIdx
    }

    /**
     * Optimize affine transform to minimize offset between matched points
     *
     * @param affineA Transform for tile A (reference)F
     * @param affineB Transform for tile B (to be optimized)
     * @param inliers Matched point pairs
     * @param stepX Additional X offset (e.g., stage step size)
     * @return Optimized affineB transform
     */
    public AffineTransform3D optimize(
            AffineTransform3D affineA,
            AffineTransform3D affineB,
            Vector<PointMatch> inliers,
            double stepX) {

        IOFunctions.println("\n=== Starting Transform Optimization ===");
        IOFunctions.println(String.format("Learning rate: %.6f, Max iterations: %d",
                learningRate, maxIterations));

        // Extract current parameters from affineB
        double m00 = affineB.get(0, 0);
        double m01 = affineB.get(0, 1);
        double m10 = affineB.get(1, 0);
        double m11 = affineB.get(1, 1);
        double tx = affineB.get(0, 3);
        double ty = affineB.get(1, 3);

        double initialRMS = calculateRMS(affineA, m00, m01, m10, m11, tx, ty, inliers, stepX);
        double bestRMS = initialRMS;
        double currentLR = learningRate;

        // Track BEST parameters
        double bestM00 = m00, bestM01 = m01, bestM10 = m10, bestM11 = m11;
        double bestTx = tx, bestTy = ty;

        IOFunctions.println(String.format("  Initial RMS: %.4f px", initialRMS));
        int i = 0;
        double[] save_RMS = new double[400000];
        for (int iter = 0; iter < maxIterations; iter++) {
            double[] grads = calculateGradients(affineA, m00, m01, m10, m11, tx, ty, inliers, stepX);

            // Update ALL parameters independently
            m00 -= currentLR * grads[0];
            m01 -= currentLR * grads[1];
            m10 -= currentLR * grads[2];
            m11 -= currentLR * grads[3];
            tx  -= currentLR * grads[4];
            ty  -= currentLR * grads[5];

            // Calculate new RMS
            double currentRMS = calculateRMS(affineA, m00, m01, m10, m11, tx, ty, inliers, stepX);

            // Check for divergence
            if (Double.isNaN(currentRMS) || Double.isInfinite(currentRMS) || currentRMS > bestRMS * 1.5) {
                currentLR *= 0.5;

                // Revert to BEST parameters
                m00 = bestM00;
                m01 = bestM01;
                m10 = bestM10;
                m11 = bestM11;
                tx = bestTx;
                ty = bestTy;

                if (currentLR < 1e-10) {
                    IOFunctions.println("  Learning rate too small, stopping");
                    break;
                }
                continue;
            }

            // Track best
            if (currentRMS < bestRMS) {
                bestRMS = currentRMS;
                bestM00 = m00;
                bestM01 = m01;
                bestM10 = m10;
                bestM11 = m11;
                bestTx = tx;
                bestTy = ty;
            }

            if (iter == 0)
            {
                IOFunctions.println("Iteration is in progress...Please wait patiently.");
                save_RMS[0] = currentRMS;
            }
            // Print progress
            if (iter % 500000 == 0 || iter < 10) {
                IOFunctions.println(String.format("  Iteration %4d: RMS = %.4f px", iter, currentRMS));
            }

            // Check convergence
            if (currentRMS < RMSThreshold) {
                break;
            }
            if (iter > 0 && iter % patienceWindow == 0) {
                double rmsImprovement = Math.abs(save_RMS[0] - currentRMS);
                if (rmsImprovement < minDelta) {
                    IOFunctions.println(String.format("  Early stop: RMS improvement (%.6f) below threshold (%.6f) at iteration %d",
                            rmsImprovement, minDelta, iter));
                    break;
                }
                save_RMS[0] = currentRMS; // Update reference point
            }
        }

        IOFunctions.println(String.format("Final RMS: %.4f px (improvement: %.4f px)\n",
                bestRMS, initialRMS - bestRMS));

        IOFunctions.println("=== Optimized Transform Matrix ===");
        IOFunctions.println(String.format("Full matrix:"));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", bestM00, bestM01, bestTx));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]", bestM10, bestM11, bestTy));
        IOFunctions.println(String.format("  [%.6f  %.6f  %.4f]\n", 0.0, 0.0, 1.0));

// Calculate rotation angle (in degrees)
        double rotationRadians = Math.atan2(bestM10, bestM00);
        double rotationDegrees = Math.toDegrees(rotationRadians);

// Calculate scaling factors
        double scaleX = Math.sqrt(bestM00 * bestM00 + bestM10 * bestM10);
        double scaleY = Math.sqrt(bestM01 * bestM01 + bestM11 * bestM11);

// Check for shear (should be near 0 for pure rotation+scale)
        double shear = (bestM00 * bestM01 + bestM10 * bestM11) / (scaleX * scaleY);

        IOFunctions.println(String.format("Rotation:    %.4f degrees (%.6f radians)", rotationDegrees, rotationRadians));
        IOFunctions.println(String.format("Scale X:     %.6f", scaleX));
        IOFunctions.println(String.format("Scale Y:     %.6f", scaleY));
        IOFunctions.println(String.format("Shear:       %.6f ", shear));
        IOFunctions.println(String.format("Translation: (%.4f, %.4f)\n", bestTx, bestTy));

        // Create optimized transform using BEST values
        AffineTransform3D optimizedAffine = new AffineTransform3D();
        optimizedAffine.set(bestM00, 0, 0);
        optimizedAffine.set(bestM01, 0, 1);
        optimizedAffine.set(0.0, 0, 2);
        optimizedAffine.set(bestTx, 0, 3);

        optimizedAffine.set(bestM10, 1, 0);
        optimizedAffine.set(bestM11, 1, 1);
        optimizedAffine.set(0.0, 1, 2);
        optimizedAffine.set(bestTy, 1, 3);

        optimizedAffine.set(0.0, 2, 0);
        optimizedAffine.set(0.0, 2, 1);
        optimizedAffine.set(1.0, 2, 2);
        optimizedAffine.set(0.0, 2, 3);

        return optimizedAffine;
    }
    private double calculateRMS(AffineTransform3D affineA,
                                double m00, double m01, double m10, double m11, double tx, double ty,
                                Vector<PointMatch> inliers, double stepX) {
        double sumSquared = 0.0;

        for (PointMatch pm : inliers) {
            double[] pA_local = pm.getP1().getL();
            double[] pB_local = pm.getP2().getL();

            double pA_x = affineA.get(0, 0) * pA_local[0] + affineA.get(0, 1) * pA_local[1] + affineA.get(0, 3);
            double pA_y = affineA.get(1, 0) * pA_local[0] + affineA.get(1, 1) * pA_local[1] + affineA.get(1, 3);

            double pB_x = m00 * pB_local[0] + m01 * pB_local[1] + tx + stepX;
//            double pB_x = m00 * pB_local[0] + m01 * pB_local[1] + tx;
            double pB_y = m10 * pB_local[0] + m11 * pB_local[1] + ty;

            double dx = pA_x - pB_x;
            double dy = pA_y - pB_y;

            sumSquared += dx * dx + dy * dy;
        }

        return Math.sqrt(sumSquared / inliers.size());
    }

    private double[] calculateGradients(AffineTransform3D affineA,
                                        double m00, double m01, double m10, double m11, double tx, double ty,
                                        Vector<PointMatch> inliers, double stepX) {
        double gM00 = 0, gM01 = 0, gM10 = 0, gM11 = 0, gTX = 0, gTY = 0;

        for (PointMatch pm : inliers) {
            double[] pA_local = pm.getP1().getL();
            double[] pB_local = pm.getP2().getL();

            double pA_x = affineA.get(0, 0) * pA_local[0] + affineA.get(0, 1) * pA_local[1] + affineA.get(0, 3);
            double pA_y = affineA.get(1, 0) * pA_local[0] + affineA.get(1, 1) * pA_local[1] + affineA.get(1, 3);

            double pB_x = m00 * pB_local[0] + m01 * pB_local[1] + tx + stepX;
//            double pB_x = m00 * pB_local[0] + m01 * pB_local[1] + tx;
            double pB_y = m10 * pB_local[0] + m11 * pB_local[1] + ty;

            double dx = pA_x - pB_x;
            double dy = pA_y - pB_y;

            gM00 += -2 * dx * pB_local[0];
            gM01 += -2 * dx * pB_local[1];
            gTX  += -2 * dx;
            gM10 += -2 * dy * pB_local[0];
            gM11 += -2 * dy * pB_local[1];
            gTY  += -2 * dy;
        }

        int n = inliers.size();
        return new double[]{gM00/n, gM01/n, gM10/n, gM11/n, gTX/n, gTY/n};
    }
}