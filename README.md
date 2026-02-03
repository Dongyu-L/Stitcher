## Quick Start (Command Line)

### Prerequisites

- Java 8 or higher
- Maven 3.x

### Build

```bash
mvn compile
```

### Run (GUI Mode)

```bash
mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection"
```

### Run (Command Line Mode)

You can specify all parameters via command line arguments:

```bash
mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection" \
  -Dexec.args="--folder /path/to/images --gridX 5 --gridY 3 --overlap 15"
```

**Command Line Options:**

| Option | Short | Default | Description |
|--------|-------|---------|-------------|
| `--folder` | `-f` | (required) | Path to image folder |
| `--gridX` | `-x` | Number of images | Grid columns |
| `--gridY` | `-y` | 1 | Grid rows |
| `--overlap` | `-o` | 10 | Overlap percentage |
| `--pixelSize` | `-p` | 1,1,1 | Pixel size X,Y,Z in µm |
| `--name` | `-n` | my_dataset | Dataset name |
| `--help` | `-h` | | Show help message |

**Examples:**

```bash
# 5x3 grid with 15% overlap
mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection" \
  -Dexec.args="--folder C:/images --gridX 5 --gridY 3 --overlap 15"

# Custom pixel size (0.5µm in X/Y, 1µm in Z)
mvn exec:java -Dexec.mainClass="net.preibisch.stitcher.plugin.FileSelection" \
  -Dexec.args="-f /data/tiles -x 4 -y 2 -o 20 -p 0.5,0.5,1.0 -n my_experiment"
```

### Workflow

1. **Select Folder** - Choose a folder containing images (TIF, PNG, JPG, BMP)
2. **Configure Dataset** - Set grid size, overlap percentage, pixel calibration
3. **Auto Stitching** - Pipeline runs automatically:
   - Phase Correlation (pairwise shifts)
   - Global Optimization
   - SIFT Refinement (optional)
4. **Manual Adjustment** - StitchingExplorer GUI opens for fine-tuning

### Project Structure

| Class | Path | Description |
|-------|------|-------------|
| `FileSelection` | `src/main/java/net/preibisch/stitcher/plugin/FileSelection.java` | Entry point - folder selection and dataset creation |
| `Pipeline` | `src/main/java/net/preibisch/stitcher/plugin/Pipeline.java` | Automated stitching workflow |
| `Calculate_Pairwise_Shifts` | `src/main/java/net/preibisch/stitcher/plugin/Calculate_Pairwise_Shifts.java` | Phase correlation registration |
| `SIFT_and_Stitch` | `src/main/java/net/preibisch/stitcher/plugin/SIFT_and_Stitch.java` | SIFT feature-based refinement |

---

## Configuration Parameters

### Dataset Configuration

These parameters can be set via **GUI dialog** or **command line arguments**:

| Parameter | CLI Option | Default | Description |
|-----------|------------|---------|-------------|
| **Dataset name** | `--name`, `-n` | `my_dataset` | Name for the output XML file |
| **Grid columns (X)** | `--gridX`, `-x` | Number of images | Number of tiles horizontally |
| **Grid rows (Y)** | `--gridY`, `-y` | 1 | Number of tiles vertically |
| **Overlap percentage** | `--overlap`, `-o` | 10% | Overlap between adjacent tiles |
| **Pixel size X/Y/Z** | `--pixelSize`, `-p` | 1.0 µm | Voxel calibration (comma-separated: `x,y,z`) |

**How to modify:** Use command line arguments (see above) or modify defaults in `FileSelection.java:81-87`

The step size between tiles is calculated as:
```
stepX = tileWidth × (1 - overlapPercent / 100)
stepY = tileHeight × (1 - overlapPercent / 100)
```

### SIFT Parameters (Pipeline.java)

These parameters can be modified in the `Pipeline` constructor:

| Parameter | Default | Description |
|-----------|---------|-------------|
| `initialSigma` | 1.5 | Initial Gaussian blur. Higher (1.6-2.0) detects larger, more stable features |
| `steps` | 8 | Scale samples between octaves. More = higher precision but slower |
| `minOctaveSize` | 16 | Minimum image dimension to process. Higher skips small features |
| `maxOctaveSize` | 1024 | Maximum image dimension to process |
| `fdSize` | 4 | Feature descriptor grid size (4×4 = 16 spatial bins) |
| `fdBins` | 8 | Number of orientation bins per spatial bin |

### Phase Correlation Parameters (Pipeline.java)

| Parameter | Default | Description |
|-----------|---------|-------------|
| `downsampling` | {1, 1, 1} | Downsampling factor in (X, Y, Z). Set to {2, 2, 1} for faster processing |
