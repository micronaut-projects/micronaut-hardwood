/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.hardwood.serde;

import dev.hardwood.reader.FilterPredicate;
import dev.hardwood.reader.RowGroupPredicate;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Per-file options for reading Parquet records with {@link ParquetMapper}.
 *
 * @since 1.0.0
 */
public final class ParquetReadOptions {

    private static final ParquetReadOptions DEFAULTS = builder().build();

    private final @Nullable FilterPredicate filter;
    private final @Nullable RowGroupPredicate rowGroupFilter;
    private final @Nullable Long skip;
    private final @Nullable Long limit;
    private final @Nullable Long tail;
    private final @Nullable Class<?> view;

    private ParquetReadOptions(@Nullable FilterPredicate filter,
                               @Nullable RowGroupPredicate rowGroupFilter,
                               @Nullable Long skip,
                               @Nullable Long limit,
                               @Nullable Long tail,
                               @Nullable Class<?> view) {
        this.filter = filter;
        this.rowGroupFilter = rowGroupFilter;
        this.skip = skip;
        this.limit = limit;
        this.tail = tail;
        this.view = view;
    }

    /**
     * @return The default read options
     */
    public static ParquetReadOptions defaults() {
        return DEFAULTS;
    }

    /**
     * @return A new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @return The row/page/Bloom-filter predicate pushed down to Hardwood, or null
     */
    public @Nullable FilterPredicate filter() {
        return filter;
    }

    /**
     * @return The row-group predicate pushed down to Hardwood, or null
     */
    public @Nullable RowGroupPredicate rowGroupFilter() {
        return rowGroupFilter;
    }

    /**
     * @return The number of matching rows to skip, or null
     */
    public @Nullable Long skip() {
        return skip;
    }

    /**
     * @return The maximum number of matching rows to read, or null
     */
    public @Nullable Long limit() {
        return limit;
    }

    /**
     * @return The number of rows to read from the end of the file, or null
     */
    public @Nullable Long tail() {
        return tail;
    }

    /**
     * @return The Micronaut Serialization view class, or null
     */
    public @Nullable Class<?> view() {
        return view;
    }

    /**
     * Builder for {@link ParquetReadOptions}.
     *
     * @since 1.0.0
     */
    public static final class Builder {

        private @Nullable FilterPredicate filter;
        private @Nullable RowGroupPredicate rowGroupFilter;
        private @Nullable Long skip;
        private @Nullable Long limit;
        private @Nullable Long tail;
        private @Nullable Class<?> view;

        private Builder() {
        }

        /**
         * Push a filter predicate down to Hardwood (enabling statistics, page-index, and Bloom-filter pruning).
         *
         * @param filter The filter predicate
         * @return This builder
         */
        public Builder filter(FilterPredicate filter) {
            this.filter = Objects.requireNonNull(filter, "filter");
            return this;
        }

        /**
         * Push a row-group predicate down to Hardwood. This works for a single file.
         *
         * @param rowGroupFilter The row-group predicate
         * @return This builder
         */
        public Builder rowGroupFilter(RowGroupPredicate rowGroupFilter) {
            this.rowGroupFilter = Objects.requireNonNull(rowGroupFilter, "rowGroupFilter");
            return this;
        }

        /**
         * Skip the first {@code skip} matching rows.
         *
         * @param skip Number of rows to skip, zero or greater
         * @return This builder
         */
        public Builder skip(long skip) {
            if (skip < 0) {
                throw new IllegalArgumentException("skip must be zero or greater, but was " + skip);
            }
            this.skip = skip;
            return this;
        }

        /**
         * Read at most {@code limit} matching rows.
         *
         * @param limit Maximum number of rows, zero or greater
         * @return This builder
         */
        public Builder limit(long limit) {
            if (limit < 0) {
                throw new IllegalArgumentException("limit must be zero or greater, but was " + limit);
            }
            this.limit = limit;
            return this;
        }

        /**
         * Read only the last rows of the file. Hardwood does not read the row groups before them.
         *
         * <p>This works for a single file and not together with a filter, {@link #skip(long)} or
         * {@link #limit(long)}, which would leave open how many rows there are.</p>
         *
         * @param tail Number of rows, greater than zero
         * @return This builder
         */
        public Builder tail(long tail) {
            if (tail <= 0) {
                throw new IllegalArgumentException("tail must be greater than zero, but was " + tail);
            }
            this.tail = tail;
            return this;
        }

        /**
         * Set the Micronaut Serialization view used when decoding records.
         *
         * @param view The view class
         * @return This builder
         */
        public Builder view(Class<?> view) {
            this.view = Objects.requireNonNull(view, "view");
            return this;
        }

        /**
         * Build the immutable options instance.
         *
         * @return The read options
         * @throws IllegalArgumentException if {@link #tail(long)} is set together with an option that it does not work with
         */
        public ParquetReadOptions build() {
            if (tail != null && (filter != null || rowGroupFilter != null || skip != null || limit != null)) {
                throw new IllegalArgumentException("tail cannot be combined with a filter, skip or limit");
            }
            return new ParquetReadOptions(filter, rowGroupFilter, skip, limit, tail, view);
        }
    }
}
